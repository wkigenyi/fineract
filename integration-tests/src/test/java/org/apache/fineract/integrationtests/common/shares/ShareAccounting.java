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
package org.apache.fineract.integrationtests.common.shares;

import static org.apache.fineract.client.feign.util.FeignCalls.ok;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.fineract.client.models.JournalEntryTransactionItem;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignShareAccountHelper;
import org.apache.fineract.integrationtests.client.feign.modules.SavingsRequestBuilders;
import org.apache.fineract.integrationtests.client.feign.modules.SavingsTestData;
import org.apache.fineract.integrationtests.common.accounting.Account;

/**
 * A client with a share product and a savings product that both use cash-based accounting, each mapped to its own new
 * GL accounts, so that a test can check the exact journal entries of one share transaction.
 */
record ShareAccounting(BankayoShareTestSupport support, Long clientId, Long shareProductId, Long reference, Long suspense, Long equity,
        Long feeIncome, Long liabilityTransfer) {

    static final int PURCHASE_CHARGE = 14;
    static final int REDEEM_CHARGE = 15;
    private static final int LIABILITY_TRANSFER = 200;

    static ShareAccounting create(final BankayoShareTestSupport support) {
        final Account reference = support.accountHelper.createAssetAccount("ShareReference");
        final Account suspense = support.accountHelper.createLiabilityAccount("ShareSuspense");
        final Account equity = support.accountHelper.createEquityAccount("ShareEquity");
        final Account feeIncome = support.accountHelper.createIncomeAccount("ShareFeeIncome");
        final Long shareProductId = support.shareAccountHelper.createShareProduct(FeignShareAccountHelper.defaultShareProduct()
                .accountingRule(SavingsTestData.AccountingRule.CASH_BASED).shareReferenceId(SavingsRequestBuilders.accountId(reference))
                .shareSuspenseId(SavingsRequestBuilders.accountId(suspense)).shareEquityId(SavingsRequestBuilders.accountId(equity))
                .incomeFromFeeAccountId(SavingsRequestBuilders.accountId(feeIncome)));
        return new ShareAccounting(support, support.clientHelper.createClient(), shareProductId,
                SavingsRequestBuilders.accountId(reference), SavingsRequestBuilders.accountId(suspense),
                SavingsRequestBuilders.accountId(equity), SavingsRequestBuilders.accountId(feeIncome), liabilityTransferAccount(support));
    }

    /** The mapping is organisation-wide, so use the one that exists and create it only on a new database. */
    private static Long liabilityTransferAccount(final BankayoShareTestSupport support) {
        return support.financialActivityHelper.getAllMappings().stream()
                .filter(mapping -> mapping.getFinancialActivityData().getId().intValue() == LIABILITY_TRANSFER)
                .map(mapping -> mapping.getGlAccountData().getId().longValue()).findFirst().orElseGet(() -> {
                    final Account account = support.accountHelper.createLiabilityAccount("LiabilityTransfer");
                    support.financialActivityHelper.createMapping(LIABILITY_TRANSFER, account);
                    return SavingsRequestBuilders.accountId(account);
                });
    }

    Long openSavingsAccount() {
        return support.openSavingsAccount(clientId, SavingsRequestBuilders.withCashBasedAccounting(
                SavingsRequestBuilders.defaultSavingsProduct(), support.accountHelper.createAssetAccount("SavingsReference"),
                support.accountHelper.createLiabilityAccount("SavingsControl"), support.accountHelper.createIncomeAccount("SavingsIncome"),
                support.accountHelper.createExpenseAccount("SavingsExpense")));
    }

    Long createShareAccount(final Long savingsId, final long shares, final String date, final boolean useSavings, final Long chargeId) {
        return support.createShareAccount(clientId, shareProductId, savingsId, shares, date, useSavings, chargeId);
    }

    Long createActiveShareAccount(final Long savingsId, final long shares, final String date, final Long chargeId) {
        final Long shareAccountId = createShareAccount(savingsId, shares, date, false, chargeId);
        support.approve(shareAccountId, date);
        support.activate(shareAccountId, date);
        return shareAccountId;
    }

    Entry debit(final Long accountId, final int amount) {
        return new Entry(accountId, "DEBIT", amount);
    }

    Entry credit(final Long accountId, final int amount) {
        return new Entry(accountId, "CREDIT", amount);
    }

    /** Checks all the entries of one share transaction. Expected entries of zero must not have been posted. */
    void assertShareEntries(final Long shareTransactionId, final Entry... expected) {
        assertEquals(Arrays.stream(expected).filter(entry -> entry.amount() != 0).map(this::describe).sorted().toList(),
                shareEntries(shareTransactionId).stream().map(Entry::of).map(this::describe).sorted().toList());
    }

    /**
     * Checks that the savings side moved the given amount through liability transfer and that the share transaction
     * cleared it. Reversals of the share entries count too.
     */
    void assertLiabilityTransferNetsToZero(final Long savingsId, final int transferred, final Long shareTransactionId) {
        final List<JournalEntryTransactionItem> savingsEntries = onLiabilityTransfer(
                support.journalEntryHelper.getJournalEntriesForSavings(savingsId).getPageItems());
        final List<JournalEntryTransactionItem> shareEntries = Stream.concat(onLiabilityTransfer(shareEntries(shareTransactionId)).stream(),
                liabilityTransferReversals(shareTransactionId).stream()).toList();
        assertEquals(0, BigDecimal.valueOf(transferred).compareTo(net(savingsEntries).abs()));
        assertEquals(0, BigDecimal.ZERO.compareTo(net(Stream.concat(savingsEntries.stream(), shareEntries.stream()).toList())));
    }

    private List<JournalEntryTransactionItem> shareEntries(final Long shareTransactionId) {
        return support.journalEntryHelper.getJournalEntriesByTransactionId("SH" + shareTransactionId).getPageItems();
    }

    /** Reversals get a transaction id of their own, only the comment names the share transaction. */
    private List<JournalEntryTransactionItem> liabilityTransferReversals(final Long shareTransactionId) {
        return ok(() -> support.client.journalEntries().retrieveAllJournalEntries(
                Map.<String, Object>of("glAccountId", liabilityTransfer, "orderBy", "id", "sortOrder", "desc", "limit", 100)))
                .getPageItems().stream()
                .filter(entry -> entry.getComments() != null && entry.getComments().endsWith(" transaction Id SH" + shareTransactionId))
                .toList();
    }

    private List<JournalEntryTransactionItem> onLiabilityTransfer(final List<JournalEntryTransactionItem> entries) {
        return entries.stream().filter(entry -> liabilityTransfer.equals(entry.getGlAccountId())).toList();
    }

    private static BigDecimal net(final List<JournalEntryTransactionItem> entries) {
        return entries.stream().map(entry -> {
            final BigDecimal amount = BigDecimal.valueOf(entry.getAmount());
            return "DEBIT".equals(entry.getEntryType().getValue()) ? amount : amount.negate();
        }).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private String describe(final Entry entry) {
        final String account;
        if (entry.accountId().equals(reference)) {
            account = "reference";
        } else if (entry.accountId().equals(suspense)) {
            account = "suspense";
        } else if (entry.accountId().equals(equity)) {
            account = "equity";
        } else if (entry.accountId().equals(feeIncome)) {
            account = "feeIncome";
        } else if (entry.accountId().equals(liabilityTransfer)) {
            account = "liabilityTransfer";
        } else {
            account = "account " + entry.accountId();
        }
        return entry.type() + " " + account + " " + entry.amount();
    }

    record Entry(Long accountId, String type, double amount) {

        static Entry of(final JournalEntryTransactionItem item) {
            return new Entry(item.getGlAccountId(), item.getEntryType().getValue(), item.getAmount());
        }
    }
}
