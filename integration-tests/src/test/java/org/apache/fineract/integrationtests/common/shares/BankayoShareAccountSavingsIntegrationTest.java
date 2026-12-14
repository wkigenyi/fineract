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

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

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

    private static void assertBalance(final BigDecimal expected, final BigDecimal actual) {
        assertEquals(0, expected.compareTo(actual), () -> "expected savings balance " + expected + " but was " + actual);
    }
}
