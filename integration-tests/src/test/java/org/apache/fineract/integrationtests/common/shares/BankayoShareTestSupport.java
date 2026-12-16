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

import static org.apache.fineract.client.feign.util.FeignCalls.fail;
import static org.apache.fineract.client.feign.util.FeignCalls.ok;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.fineract.client.feign.FineractFeignClient;
import org.apache.fineract.client.feign.util.CallFailedRuntimeException;
import org.apache.fineract.client.models.ChargeCreateRequest;
import org.apache.fineract.client.models.PostSavingsProductsRequest;
import org.apache.fineract.integrationtests.client.feign.helpers.BankayoShareAccountApi;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignAccountHelper;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignChargesHelper;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignClientHelper;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignFinancialActivityAccountHelper;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignJournalEntryHelper;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignSavingsHelper;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignSavingsProductHelper;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignSavingsTransactionHelper;
import org.apache.fineract.integrationtests.client.feign.helpers.FeignShareAccountHelper;
import org.apache.fineract.integrationtests.client.feign.modules.SavingsRequestBuilders;
import org.apache.fineract.integrationtests.common.FineractFeignClientHelper;
import org.apache.fineract.integrationtests.common.Utils;

/**
 * Fixtures for the bankayo share account integration tests: clients with an active savings account and share accounts
 * linked to it, plus the map-based {@link BankayoShareAccountApi} for the bankayo-only commands.
 */
final class BankayoShareTestSupport {

    static final String DATE_FORMAT = "dd MMMM yyyy";
    static final String LOCALE = "en";

    final FineractFeignClient client = FineractFeignClientHelper.getFineractFeignClient();
    final BankayoShareAccountApi shareApi = client.create(BankayoShareAccountApi.class);
    final FeignClientHelper clientHelper = new FeignClientHelper(client);
    final FeignSavingsHelper savingsHelper = new FeignSavingsHelper(client);
    final FeignSavingsTransactionHelper savingsTransactionHelper = new FeignSavingsTransactionHelper(client);
    private final FeignSavingsProductHelper savingsProductHelper = new FeignSavingsProductHelper(client);
    final FeignShareAccountHelper shareAccountHelper = new FeignShareAccountHelper(client);
    final FeignAccountHelper accountHelper = new FeignAccountHelper(client);
    final FeignFinancialActivityAccountHelper financialActivityHelper = new FeignFinancialActivityAccountHelper(client);
    final FeignJournalEntryHelper journalEntryHelper = new FeignJournalEntryHelper(client);
    private final FeignChargesHelper chargesHelper = new FeignChargesHelper(client);

    Long createShareProduct() {
        return shareAccountHelper.createShareProduct(FeignShareAccountHelper.defaultShareProduct());
    }

    /** A flat charge on share accounts, or null when the amount is zero. */
    Long createShareCharge(final int chargeTimeType, final int amount) {
        if (amount == 0) {
            return null;
        }
        return chargesHelper.createCharge(new ChargeCreateRequest().name(Utils.uniqueRandomStringGenerator("SHARE_CHARGE_", 8))
                .chargeAppliesTo(4).chargeTimeType(chargeTimeType).chargeCalculationType(1).amount((double) amount).currencyCode("USD")
                .locale(LOCALE).active(true).penalty(false)).getResourceId();
    }

    Long openSavingsAccount(final Long clientId) {
        return openSavingsAccount(clientId, SavingsRequestBuilders.defaultSavingsProduct());
    }

    Long openSavingsAccount(final Long clientId, final PostSavingsProductsRequest product) {
        final Long savingsProductId = savingsProductHelper.createSavingsProduct(product.minRequiredOpeningBalance(BigDecimal.valueOf(1000)))
                .getResourceId();
        final Long savingsId = savingsHelper.submitApplication(clientId, savingsProductId, "08 January 2013").getSavingsId();
        savingsHelper.approveSavings(savingsId, "09 January 2013");
        savingsHelper.activateSavings(savingsId, "01 March 2013");
        return savingsId;
    }

    BigDecimal savingsBalance(final Long savingsId) {
        return savingsHelper.getSavingsSummary(savingsId).getAccountBalance();
    }

    Long createShareAccount(final Long clientId, final Long productId, final Long savingsId, final long requestedShares, final String date,
            final boolean useSavings) {
        return createShareAccount(clientId, productId, savingsId, requestedShares, date, useSavings, null);
    }

    Long createShareAccount(final Long clientId, final Long productId, final Long savingsId, final long requestedShares, final String date,
            final boolean useSavings, final Long chargeId) {
        final Map<String, Object> request = new HashMap<>();
        request.put("clientId", clientId);
        request.put("productId", productId);
        request.put("savingsAccountId", savingsId);
        request.put("requestedShares", requestedShares);
        request.put("submittedDate", date);
        request.put("applicationDate", date);
        request.put("externalId", "BK-" + clientId + "-" + System.nanoTime());
        request.put("useSavings", useSavings);
        if (chargeId != null) {
            request.put("charges", List.of(Map.of("chargeId", chargeId, "amount", chargeAmount(chargeId))));
        }
        request.put("dateFormat", DATE_FORMAT);
        request.put("locale", LOCALE);
        return ((Number) ok(() -> shareApi.createShareAccount(request)).get("resourceId")).longValue();
    }

    private BigDecimal chargeAmount(final Long chargeId) {
        return chargesHelper.getCharge(chargeId).getAmount();
    }

    Map<String, Object> approve(final Long shareAccountId, final String date) {
        return command(shareAccountId, "approve",
                Map.of("approvedDate", date, "note", "approved", "dateFormat", DATE_FORMAT, "locale", LOCALE));
    }

    Map<String, Object> activate(final Long shareAccountId, final String date) {
        return command(shareAccountId, "activate", Map.of("activatedDate", date, "dateFormat", DATE_FORMAT, "locale", LOCALE));
    }

    Map<String, Object> reject(final Long shareAccountId) {
        return command(shareAccountId, "reject", Map.of("note", "rejected"));
    }

    Long createActiveShareAccount(final Long clientId, final Long productId, final Long savingsId, final long requestedShares,
            final String date) {
        final Long shareAccountId = createShareAccount(clientId, productId, savingsId, requestedShares, date, false);
        approve(shareAccountId, date);
        activate(shareAccountId, date);
        return shareAccountId;
    }

    Map<String, Object> command(final Long shareAccountId, final String command, final Map<String, Object> request) {
        return ok(() -> shareApi.command(shareAccountId, command, request));
    }

    Map<String, Object> undoApproval(final Long shareAccountId) {
        return command(shareAccountId, "undoapproval", Map.of());
    }

    /** Runs a command that must be refused and returns the error. */
    CallFailedRuntimeException commandFails(final Long shareAccountId, final String command, final Map<String, Object> request) {
        return fail(() -> shareApi.command(shareAccountId, command, request));
    }

    static Map<String, Object> purchaseIds(final Long... ids) {
        return Map.of("requestedShares", Stream.of(ids).map(id -> Map.of("id", id)).toList());
    }

    static Map<String, Object> sharesRequest(final String date, final long shares, final Boolean useSavings) {
        final Map<String, Object> request = new HashMap<>();
        request.put("requestedDate", date);
        request.put("requestedShares", shares);
        request.put("dateFormat", DATE_FORMAT);
        request.put("locale", LOCALE);
        if (useSavings != null) {
            request.put("useSavings", useSavings);
        }
        return request;
    }

    Map<String, Object> shareAccount(final Long shareAccountId) {
        return ok(() -> shareApi.retrieveShareAccount(shareAccountId));
    }

    @SuppressWarnings("unchecked")
    long approvedShares(final Long shareAccountId) {
        return ((Number) ((Map<String, Object>) shareAccount(shareAccountId).get("summary")).get("totalApprovedShares")).longValue();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> purchasedShares(final Map<String, Object> shareAccount) {
        return (List<Map<String, Object>>) shareAccount.get("purchasedShares");
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> transactionOfType(final Map<String, Object> shareAccount, final String typeCode) {
        return purchasedShares(shareAccount).stream()
                .filter(transaction -> typeCode.equals(((Map<String, Object>) transaction.get("type")).get("code"))).findFirst()
                .orElse(null);
    }

    @SuppressWarnings("unchecked")
    static Long pendingPurchaseId(final Map<String, Object> shareAccount) {
        return purchasedShares(shareAccount).stream()
                .filter(transaction -> "purchasedSharesStatusType.applied"
                        .equals(((Map<String, Object>) transaction.get("status")).get("code")))
                .map(transaction -> ((Number) transaction.get("id")).longValue()).reduce((first, second) -> second).orElse(null);
    }
}
