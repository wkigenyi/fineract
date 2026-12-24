/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.portfolio.shareaccounts.refund.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.portfolio.account.domain.AccountTransferRepository;
import org.apache.fineract.portfolio.account.domain.AccountTransferTransaction;
import org.apache.fineract.portfolio.savings.service.SavingsAccountWritePlatformService;
import org.apache.fineract.portfolio.shareaccounts.refund.data.ExtraSharePaymentReversalItem;
import org.apache.fineract.portfolio.shareaccounts.refund.data.ExtraSharePaymentReversalRequest;
import org.apache.fineract.portfolio.shareaccounts.refund.data.ExtraSharePaymentReversalResponse;
import org.apache.fineract.portfolio.shareaccounts.refund.data.ExtraSharePaymentReversalResponse.SavingsAccountResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * bankayo, one-off. Before the fix of December 2026, approving the same share purchase twice, or approving the first
 * purchase both as additional shares and with the account, took the price from savings each time. This reverses the
 * extra transfers on their own dates, through the same savings undo that account transfer reversals use, so the running
 * balances after them are recalculated and the savings journal entries are reversed. The share side is not changed: the
 * purchase itself was right.
 *
 * The caller lists the transfers. Each must match the savings account, savings transaction, share account, amount and
 * date given for it, must not be reversed yet, and together they must not exceed, for a share account, date and amount,
 * the transfers that no approved purchase accounts for. One that is linked to a share transaction must also have an
 * earlier payment for it that stays. Any problem refuses the whole request. Unless dryRun is false, everything is done
 * and then rolled back, so the response shows the balances it would leave.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExtraSharePaymentReversalService {

    static final int MAX_TRANSFERS = 100;
    private static final int SAVINGS_WITHDRAWAL = 2;

    private final JdbcTemplate jdbcTemplate;
    private final AccountTransferRepository accountTransferRepository;
    private final SavingsAccountWritePlatformService savingsAccountWritePlatformService;

    public ExtraSharePaymentReversalResponse reverse(final ExtraSharePaymentReversalRequest request) {
        final boolean dryRun = request == null || !Boolean.FALSE.equals(request.getDryRun());
        final List<ExtraSharePaymentReversalItem> items = request == null || request.getTransfers() == null ? List.of()
                : request.getTransfers();

        final List<ApiParameterError> errors = new ArrayList<>();
        final List<Checked> checked = check(items, errors);
        if (!errors.isEmpty()) {
            throw new PlatformApiDataValidationException("validation.msg.validation.errors.exist",
                    "The extra share payments were not reversed: nothing was changed", errors);
        }

        final Map<Long, SavingsAccountResult> accounts = new LinkedHashMap<>();
        checked.stream().map(Checked::savingsAccountId).distinct().forEach(id -> accounts.put(id, SavingsAccountResult.builder()
                .savingsAccountId(id).reversedTransferIds(new ArrayList<>()).refunded(BigDecimal.ZERO).balanceBefore(balance(id)).build()));

        BigDecimal total = BigDecimal.ZERO;
        for (final Checked item : checked) {
            savingsAccountWritePlatformService.undoTransaction(item.savingsAccountId(), item.savingsTransactionId(), true);
            final AccountTransferTransaction transfer = accountTransferRepository.findById(item.transferId()).orElseThrow();
            transfer.reverse();
            accountTransferRepository.saveAndFlush(transfer);

            final SavingsAccountResult account = accounts.get(item.savingsAccountId());
            account.getReversedTransferIds().add(item.transferId());
            account.setRefunded(account.getRefunded().add(item.amount()));
            total = total.add(item.amount());
        }
        for (final SavingsAccountResult account : accounts.values()) {
            account.setBalanceAfter(balance(account.getSavingsAccountId()));
            account.setAccountNo(jdbcTemplate.queryForObject("SELECT account_no FROM m_savings_account WHERE id = ?", String.class,
                    account.getSavingsAccountId()));
        }

        if (dryRun) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        log.info("Extra share payments: {} transfers, {} in total, from {} savings accounts{}", checked.size(), total, accounts.size(),
                dryRun ? " (dry run, rolled back)" : " reversed");

        return ExtraSharePaymentReversalResponse.builder().dryRun(dryRun).reversedTransfers(checked.size()).totalAmount(total)
                .savingsAccounts(new ArrayList<>(accounts.values())).build();
    }

    private List<Checked> check(final List<ExtraSharePaymentReversalItem> items, final List<ApiParameterError> errors) {
        if (items.isEmpty()) {
            errors.add(error("transfers", "No transfers were given"));
            return List.of();
        }
        if (items.size() > MAX_TRANSFERS) {
            errors.add(error("transfers", "At most " + MAX_TRANSFERS + " transfers can be given at once"));
            return List.of();
        }

        final List<Checked> checked = new ArrayList<>();
        final Set<Long> listed = items.stream().filter(Objects::nonNull).map(ExtraSharePaymentReversalItem::getTransferId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        final Set<Long> seen = new HashSet<>();
        for (final ExtraSharePaymentReversalItem item : items) {
            final Long id = item == null ? null : item.getTransferId();
            if (item == null || id == null || item.getSavingsAccountId() == null || item.getSavingsTransactionId() == null
                    || item.getShareAccountId() == null || item.getAmount() == null || item.getTransactionDate() == null) {
                errors.add(error("transfers", "Transfer " + id + ": every field is required"));
                continue;
            }
            if (!seen.add(id)) {
                errors.add(error("transfers", "Transfer " + id + " is listed twice"));
                continue;
            }
            final LocalDate date;
            try {
                date = LocalDate.parse(item.getTransactionDate());
            } catch (DateTimeParseException e) {
                errors.add(error("transactionDate", "Transfer " + id + ": the date must be yyyy-MM-dd"));
                continue;
            }

            // t.*, because to_share_transaction_id is left over from older versions and only some tenants have it
            final List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT t.*, d.from_savings_account_id, d.to_share_account_id, st.is_reversed AS savings_txn_reversed,
                           st.transaction_type_enum AS savings_txn_type
                    FROM m_account_transfer_transaction t
                    JOIN m_account_transfer_details d ON d.id = t.account_transfer_details_id
                    LEFT JOIN m_savings_account_transaction st ON st.id = t.from_savings_transaction_id
                    WHERE t.id = ?""", id);
            if (rows.isEmpty()) {
                errors.add(error("transferId", "Transfer " + id + " does not exist"));
                continue;
            }
            final Map<String, Object> row = rows.get(0);
            final List<String> problems = new ArrayList<>();
            if (isTrue(row.get("is_reversed"))) {
                problems.add("is already reversed");
            }
            if (!sameId(row.get("from_savings_account_id"), item.getSavingsAccountId())) {
                problems.add("is not from savings account " + item.getSavingsAccountId());
            }
            if (!sameId(row.get("from_savings_transaction_id"), item.getSavingsTransactionId())) {
                problems.add("was not paid by savings transaction " + item.getSavingsTransactionId());
            }
            if (!sameId(row.get("to_share_account_id"), item.getShareAccountId())) {
                problems.add("is not to share account " + item.getShareAccountId());
            }
            if (row.get("to_share_transaction_id") instanceof Number shareTransactionId
                    && !hasEarlierPayment(id, shareTransactionId.longValue(), item.getAmount(), listed)) {
                problems.add("is linked to share transaction " + shareTransactionId + ", which has no earlier payment that stays");
            }
            if (!(row.get("amount") instanceof BigDecimal amount) || amount.compareTo(item.getAmount()) != 0) {
                problems.add("is not for " + item.getAmount());
            }
            if (!date.equals(toLocalDate(row.get("transaction_date")))) {
                problems.add("is not dated " + date);
            }
            if (isTrue(row.get("savings_txn_reversed"))) {
                problems.add("has its savings transaction reversed already");
            }
            if (!(row.get("savings_txn_type") instanceof Number type) || type.intValue() != SAVINGS_WITHDRAWAL) {
                problems.add("was not paid by a withdrawal from savings");
            }
            if (!problems.isEmpty()) {
                errors.add(error("transfers", "Transfer " + id + " " + String.join(", ", problems)));
                continue;
            }
            checked.add(new Checked(id, item.getSavingsAccountId(), item.getSavingsTransactionId(), item.getShareAccountId(),
                    item.getAmount(), date));
        }
        if (!errors.isEmpty()) {
            return checked;
        }

        // For each share account, date and amount, no more than the transfers that no approved purchase accounts for
        final Map<String, List<Checked>> groups = new LinkedHashMap<>();
        checked.forEach(c -> groups
                .computeIfAbsent(c.shareAccountId() + "/" + c.date() + "/" + c.amount().stripTrailingZeros(), k -> new ArrayList<>())
                .add(c));
        for (final List<Checked> group : groups.values()) {
            final Checked first = group.get(0);
            final int transfers = count("""
                    SELECT COUNT(*) FROM m_account_transfer_transaction t
                    JOIN m_account_transfer_details d ON d.id = t.account_transfer_details_id
                    WHERE d.to_share_account_id = ? AND t.transaction_date = ? AND t.amount = ? AND t.is_reversed = 0
                      AND t.from_savings_transaction_id IS NOT NULL""", first);
            final int purchases = count("""
                    SELECT COUNT(*) FROM m_share_account_transactions
                    WHERE account_id = ? AND transaction_date = ? AND amount = ? AND type_enum = 500 AND status_enum = 300
                      AND use_savings = 1""", first);
            if (group.size() > transfers - purchases) {
                errors.add(error("transfers",
                        "Share account " + first.shareAccountId() + " on " + first.date() + ": " + group.size() + " transfers of "
                                + first.amount() + " are listed, but only " + Math.max(0, transfers - purchases) + " of its " + transfers
                                + " are not accounted for by its " + purchases + " approved purchases"));
            }
        }
        checked.sort(Comparator.comparing(Checked::date).thenComparing(Checked::transferId));
        return checked;
    }

    /**
     * Older versions linked every transfer to the purchase it was taken for, the repeated ones too. Such a transfer is
     * extra only if an earlier one of the same amount paid for that purchase, still stands and is not listed itself.
     */
    private boolean hasEarlierPayment(final Long transferId, final Long shareTransactionId, final BigDecimal amount,
            final Set<Long> listed) {
        return jdbcTemplate.queryForList("""
                SELECT t.id FROM m_account_transfer_transaction t
                JOIN m_savings_account_transaction st ON st.id = t.from_savings_transaction_id
                WHERE t.to_share_transaction_id = ? AND t.id < ? AND t.amount = ? AND t.is_reversed = 0 AND st.is_reversed = 0""",
                Long.class, shareTransactionId, transferId, amount).stream().anyMatch(id -> !listed.contains(id));
    }

    private int count(final String sql, final Checked c) {
        final Integer n = jdbcTemplate.queryForObject(sql, Integer.class, c.shareAccountId(), c.date(), c.amount());
        return n == null ? 0 : n;
    }

    private BigDecimal balance(final Long savingsAccountId) {
        return jdbcTemplate.queryForObject("SELECT account_balance_derived FROM m_savings_account WHERE id = ?", BigDecimal.class,
                savingsAccountId);
    }

    private static boolean isTrue(final Object value) {
        return value instanceof Boolean b ? b : value instanceof Number n && n.intValue() != 0;
    }

    private static boolean sameId(final Object value, final Long expected) {
        return value instanceof Number n && Objects.equals(n.longValue(), expected);
    }

    private static LocalDate toLocalDate(final Object value) {
        if (value instanceof LocalDate d) {
            return d;
        }
        if (value instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        return value == null ? null : LocalDate.parse(value.toString().substring(0, 10));
    }

    private static ApiParameterError error(final String parameter, final String message) {
        return ApiParameterError.parameterError("error.msg.share.refund.refused", message, parameter);
    }

    private record Checked(Long transferId, Long savingsAccountId, Long savingsTransactionId, Long shareAccountId, BigDecimal amount,
            LocalDate date) {
    }
}
