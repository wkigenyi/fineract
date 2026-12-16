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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.fineract.client.feign.util.CallFailedRuntimeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * bankayo: buying shares with money from the client's linked savings account and redeeming shares into it
 * ({@code useSavings}). Funds are not held when shares are requested; the savings account is only debited when the
 * purchase is approved, and is credited when shares are redeemed. The default share product prices a share at 2.
 */
public class BankayoShareAccountSavingsIntegrationTest {

    private static final String DATE = "01 January 2023";
    private static final String NEXT_DAY = "02 January 2023";
    private static final BigDecimal SHARE_PRICE = BigDecimal.valueOf(2);

    private final BankayoShareTestSupport support = new BankayoShareTestSupport();

    @Test
    public void approvingPurchaseWithSavingsDebitsSavingsOnApprovalOnly() {
        final Long clientId = support.clientHelper.createClient();
        final Long productId = support.createShareProduct();
        final Long savingsId = support.openSavingsAccount(clientId);
        support.savingsTransactionHelper.deposit(savingsId, "1500", DATE);
        final BigDecimal balanceBeforeRequest = support.savingsBalance(savingsId);

        final Long shareAccountId = support.createShareAccount(clientId, productId, savingsId, 10, DATE, true);
        assertNotNull(shareAccountId);
        assertBalance(balanceBeforeRequest, support.savingsBalance(savingsId));

        support.approve(shareAccountId, DATE);

        assertBalance(balanceBeforeRequest.subtract(SHARE_PRICE.multiply(BigDecimal.TEN)), support.savingsBalance(savingsId));
    }

    @Test
    public void rejectingPurchaseWithSavingsLeavesSavingsUntouched() {
        final Long clientId = support.clientHelper.createClient();
        final Long productId = support.createShareProduct();
        final Long savingsId = support.openSavingsAccount(clientId);
        support.savingsTransactionHelper.deposit(savingsId, "1500", DATE);
        final BigDecimal balanceBeforeRequest = support.savingsBalance(savingsId);

        final Long shareAccountId = support.createShareAccount(clientId, productId, savingsId, 10, DATE, true);
        support.reject(shareAccountId);

        assertBalance(balanceBeforeRequest, support.savingsBalance(savingsId));
    }

    @Test
    public void additionalSharesBoughtWithSavingsAreDebitedWhenApproved() {
        final Long clientId = support.clientHelper.createClient();
        final Long productId = support.createShareProduct();
        final Long savingsId = support.openSavingsAccount(clientId);
        support.savingsTransactionHelper.deposit(savingsId, "2000", DATE);
        final Long shareAccountId = support.createActiveShareAccount(clientId, productId, savingsId, 10, DATE);
        final BigDecimal balanceBeforeRequest = support.savingsBalance(savingsId);

        support.command(shareAccountId, "applyadditionalshares", BankayoShareTestSupport.sharesRequest(NEXT_DAY, 5, true));
        assertBalance(balanceBeforeRequest, support.savingsBalance(savingsId));

        final Long pendingPurchaseId = BankayoShareTestSupport.pendingPurchaseId(support.shareAccount(shareAccountId));
        assertNotNull(pendingPurchaseId);
        support.command(shareAccountId, "approveadditionalshares", Map.of("requestedShares", List.of(Map.of("id", pendingPurchaseId))));

        assertBalance(balanceBeforeRequest.subtract(SHARE_PRICE.multiply(BigDecimal.valueOf(5))), support.savingsBalance(savingsId));
        assertEquals(15L, support.approvedShares(shareAccountId));
    }

    @Test
    public void redeemingToSavingsCreditsTheProceeds() {
        final Long clientId = support.clientHelper.createClient();
        final Long productId = support.createShareProduct();
        final Long savingsId = support.openSavingsAccount(clientId);
        support.savingsTransactionHelper.deposit(savingsId, "2000", DATE);
        final Long shareAccountId = support.createActiveShareAccount(clientId, productId, savingsId, 10, DATE);
        final BigDecimal balanceBeforeRedeem = support.savingsBalance(savingsId);

        final Map<String, Object> response = support.command(shareAccountId, "redeemshares",
                BankayoShareTestSupport.sharesRequest(NEXT_DAY, 5, true));

        @SuppressWarnings("unchecked")
        final Map<String, Object> changes = (Map<String, Object>) response.get("changes");
        assertNotNull(changes.get("savingsTransactionId"));
        assertBalance(balanceBeforeRedeem.add(SHARE_PRICE.multiply(BigDecimal.valueOf(5))), support.savingsBalance(savingsId));
        assertEquals(5L, support.approvedShares(shareAccountId));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 3 })
    public void purchaseWithSavingsClearsLiabilityTransferOnApproval(final int charge) {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createShareAccount(savingsId, 10, DATE, true,
                support.createShareCharge(ShareAccounting.PURCHASE_CHARGE, charge));
        final Long purchaseId = BankayoShareTestSupport.pendingPurchaseId(support.shareAccount(shareAccountId));
        accounting.assertShareEntries(purchaseId);

        support.approve(shareAccountId, DATE);

        accounting.assertShareEntries(purchaseId, accounting.debit(accounting.liabilityTransfer(), 20 + charge),
                accounting.credit(accounting.equity(), 20), accounting.credit(accounting.feeIncome(), charge));
        accounting.assertLiabilityTransferNetsToZero(savingsId, 20 + charge, purchaseId);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 3 })
    public void additionalSharesWithSavingsClearLiabilityTransferOnApproval(final int charge) {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createActiveShareAccount(savingsId, 10, DATE,
                support.createShareCharge(ShareAccounting.PURCHASE_CHARGE, charge));

        support.command(shareAccountId, "applyadditionalshares", BankayoShareTestSupport.sharesRequest(NEXT_DAY, 5, true));
        final Long purchaseId = BankayoShareTestSupport.pendingPurchaseId(support.shareAccount(shareAccountId));
        accounting.assertShareEntries(purchaseId);
        support.command(shareAccountId, "approveadditionalshares", Map.of("requestedShares", List.of(Map.of("id", purchaseId))));

        accounting.assertShareEntries(purchaseId, accounting.debit(accounting.liabilityTransfer(), 10 + charge),
                accounting.credit(accounting.equity(), 10), accounting.credit(accounting.feeIncome(), charge));
        accounting.assertLiabilityTransferNetsToZero(savingsId, 10 + charge, purchaseId);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 3 })
    public void redeemingToSavingsClearsLiabilityTransfer(final int charge) {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createActiveShareAccount(savingsId, 10, DATE,
                support.createShareCharge(ShareAccounting.REDEEM_CHARGE, charge));

        final Long redeemId = redeem(shareAccountId, true);

        accounting.assertShareEntries(redeemId, accounting.debit(accounting.equity(), 10),
                accounting.credit(accounting.liabilityTransfer(), 10 - charge), accounting.credit(accounting.feeIncome(), charge));
        accounting.assertLiabilityTransferNetsToZero(savingsId, 10 - charge, redeemId);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 3 })
    public void purchaseWithoutSavingsStillPostsThroughSharesSuspense(final int charge) {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createShareAccount(savingsId, 10, DATE, false,
                support.createShareCharge(ShareAccounting.PURCHASE_CHARGE, charge));
        final Long purchaseId = BankayoShareTestSupport.pendingPurchaseId(support.shareAccount(shareAccountId));

        support.approve(shareAccountId, DATE);

        accounting.assertShareEntries(purchaseId, accounting.debit(accounting.reference(), 20 + charge),
                accounting.credit(accounting.suspense(), 20), accounting.credit(accounting.feeIncome(), charge),
                accounting.debit(accounting.suspense(), 20), accounting.credit(accounting.equity(), 20));
        accounting.assertLiabilityTransferNetsToZero(savingsId, 0, purchaseId);
    }

    @Test
    public void redeemingWithoutSavingsStillCreditsSharesReference() {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createActiveShareAccount(savingsId, 10, DATE, null);

        final Long redeemId = redeem(shareAccountId, false);

        accounting.assertShareEntries(redeemId, accounting.debit(accounting.equity(), 10), accounting.credit(accounting.reference(), 10));
        accounting.assertLiabilityTransferNetsToZero(savingsId, 0, redeemId);
    }

    @Test
    public void approvingAdditionalSharesAgainIsRefusedAndTakesNoMoney() {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createActiveShareAccount(savingsId, 10, DATE, null);
        final Long purchaseId = applyForAdditionalShares(shareAccountId);
        final BigDecimal balanceBeforeApproval = support.savingsBalance(savingsId);

        assertNotPending(support.commandFails(shareAccountId, "approveadditionalshares",
                BankayoShareTestSupport.purchaseIds(purchaseId, purchaseId)));
        assertBalance(balanceBeforeApproval, support.savingsBalance(savingsId));

        support.command(shareAccountId, "approveadditionalshares", BankayoShareTestSupport.purchaseIds(purchaseId));
        final BigDecimal balanceAfterApproval = support.savingsBalance(savingsId);
        assertBalance(balanceBeforeApproval.subtract(BigDecimal.TEN), balanceAfterApproval);

        assertNotPending(support.commandFails(shareAccountId, "approveadditionalshares", BankayoShareTestSupport.purchaseIds(purchaseId)));
        assertNotPending(support.commandFails(shareAccountId, "rejectadditionalshares", BankayoShareTestSupport.purchaseIds(purchaseId)));

        assertBalance(balanceAfterApproval, support.savingsBalance(savingsId));
        assertEquals(15L, support.approvedShares(shareAccountId));
        accounting.assertLiabilityTransferNetsToZero(savingsId, 10, purchaseId);
    }

    @Test
    public void approvingRejectedAdditionalSharesIsRefused() {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createActiveShareAccount(savingsId, 10, DATE, null);
        final Long purchaseId = applyForAdditionalShares(shareAccountId);
        final BigDecimal balance = support.savingsBalance(savingsId);
        support.command(shareAccountId, "rejectadditionalshares", BankayoShareTestSupport.purchaseIds(purchaseId));

        assertNotPending(support.commandFails(shareAccountId, "approveadditionalshares", BankayoShareTestSupport.purchaseIds(purchaseId)));

        assertBalance(balance, support.savingsBalance(savingsId));
        assertEquals(10L, support.approvedShares(shareAccountId));
    }

    @Test
    public void sharesOfAnApplicationCannotBeApprovedAsAdditionalShares() {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createShareAccount(savingsId, 10, DATE, true, null);
        final Long purchaseId = BankayoShareTestSupport.pendingPurchaseId(support.shareAccount(shareAccountId));
        final BigDecimal balance = support.savingsBalance(savingsId);

        final CallFailedRuntimeException error = support.commandFails(shareAccountId, "approveadditionalshares",
                BankayoShareTestSupport.purchaseIds(purchaseId));

        assertTrue(error.getMessage().contains("is.not.in.active.state"), error::getMessage);
        assertBalance(balance, support.savingsBalance(savingsId));
    }

    @Test
    public void simultaneousApprovalsTakeTheMoneyOnce() throws Exception {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final Long shareAccountId = accounting.createActiveShareAccount(savingsId, 10, DATE, null);
        BigDecimal balance = support.savingsBalance(savingsId);

        for (int round = 1; round <= 5; round++) {
            final Long purchaseId = applyForAdditionalShares(shareAccountId);

            final int approved = approveSimultaneously(4, shareAccountId, purchaseId);

            assertEquals(1, approved);
            balance = balance.subtract(BigDecimal.TEN);
            assertBalance(balance, support.savingsBalance(savingsId));
            assertEquals(10L + 5L * round, support.approvedShares(shareAccountId));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 3 })
    public void undoingApprovalReturnsTheMoneyAndApprovingAgainTakesItOnce(final int charge) {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final BigDecimal balanceBeforeApproval = support.savingsBalance(savingsId);
        final Long shareAccountId = accounting.createShareAccount(savingsId, 10, DATE, true,
                support.createShareCharge(ShareAccounting.PURCHASE_CHARGE, charge));
        final Long purchaseId = BankayoShareTestSupport.pendingPurchaseId(support.shareAccount(shareAccountId));
        final BigDecimal price = BigDecimal.valueOf(20 + charge);

        for (int round = 0; round < 2; round++) {
            support.approve(shareAccountId, DATE);
            assertBalance(balanceBeforeApproval.subtract(price), support.savingsBalance(savingsId));
            accounting.assertLiabilityTransferNetsToZero(savingsId, 20 + charge, purchaseId);

            support.undoApproval(shareAccountId);
            assertBalance(balanceBeforeApproval, support.savingsBalance(savingsId));
            accounting.assertLiabilityTransferNetsToZero(savingsId, 0, purchaseId);
        }

        support.reject(shareAccountId);
        assertBalance(balanceBeforeApproval, support.savingsBalance(savingsId));
    }

    @Test
    public void undoingApprovalOfSharesNotPaidFromSavingsLeavesSavingsUntouched() {
        final ShareAccounting accounting = ShareAccounting.create(support);
        final Long savingsId = fundedSavingsAccount(accounting);
        final BigDecimal balance = support.savingsBalance(savingsId);
        final Long shareAccountId = accounting.createShareAccount(savingsId, 10, DATE, false, null);

        support.approve(shareAccountId, DATE);
        support.undoApproval(shareAccountId);

        assertBalance(balance, support.savingsBalance(savingsId));
    }

    private Long applyForAdditionalShares(final Long shareAccountId) {
        support.command(shareAccountId, "applyadditionalshares", BankayoShareTestSupport.sharesRequest(NEXT_DAY, 5, true));
        return BankayoShareTestSupport.pendingPurchaseId(support.shareAccount(shareAccountId));
    }

    private int approveSimultaneously(final int requests, final Long shareAccountId, final Long purchaseId) throws Exception {
        final CyclicBarrier start = new CyclicBarrier(requests);
        final Callable<Boolean> approval = () -> {
            start.await();
            try {
                support.command(shareAccountId, "approveadditionalshares", BankayoShareTestSupport.purchaseIds(purchaseId));
                return true;
            } catch (CallFailedRuntimeException e) {
                return false;
            }
        };
        int approved = 0;
        try (ExecutorService executor = Executors.newFixedThreadPool(requests)) {
            for (final Future<Boolean> result : executor.invokeAll(Collections.nCopies(requests, approval))) {
                if (result.get()) {
                    approved++;
                }
            }
        }
        return approved;
    }

    private static void assertNotPending(final CallFailedRuntimeException error) {
        assertTrue(error.getMessage().contains("is.not.pending.for.approval"), error::getMessage);
    }

    private Long fundedSavingsAccount(final ShareAccounting accounting) {
        final Long savingsId = accounting.openSavingsAccount();
        support.savingsTransactionHelper.deposit(savingsId, "2000", DATE);
        return savingsId;
    }

    @SuppressWarnings("unchecked")
    private Long redeem(final Long shareAccountId, final boolean useSavings) {
        final Map<String, Object> response = support.command(shareAccountId, "redeemshares",
                BankayoShareTestSupport.sharesRequest(NEXT_DAY, 5, useSavings));
        return ((Number) ((Map<String, Object>) response.get("changes")).get("requestedShares")).longValue();
    }

    private static void assertBalance(final BigDecimal expected, final BigDecimal actual) {
        assertEquals(0, expected.compareTo(actual), () -> "expected savings balance " + expected + " but was " + actual);
    }
}
