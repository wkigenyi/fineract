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
import static org.apache.fineract.integrationtests.client.feign.modules.FeignErrors.errorGlobalisationCode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.HashMap;
import java.util.Map;
import org.apache.fineract.client.feign.util.CallFailedRuntimeException;
import org.junit.jupiter.api.Test;

/**
 * bankayo: ownership transfer of shares between clients ({@code command=transfershares}). No money changes hands: the
 * sending account records a transfer-out and the receiving account a transfer-in, each linked to the other.
 */
public class BankayoShareAccountTransferIntegrationTest {

    private static final String DATE = "01 January 2016";
    private static final String TRANSFER_DATE = "15 January 2016";
    private static final String TRANSFERRED_OUT = "purchasedSharesType.transferred.out";
    private static final String TRANSFERRED_IN = "purchasedSharesType.transferred.in";

    private final BankayoShareTestSupport support = new BankayoShareTestSupport();

    @Test
    public void transfersSharesBetweenClients() {
        final Long productId = support.createShareProduct();
        final Long fromAccountId = activeShareAccount(support.clientHelper.createClient(), productId, 25);
        final Long toAccountId = activeShareAccount(support.clientHelper.createClient(), productId, 10);

        final Map<String, Object> response = support.command(fromAccountId, "transfershares", transfer(toAccountId, 5));

        assertNotNull(response.get("resourceId"));
        @SuppressWarnings("unchecked")
        final Map<String, Object> changes = (Map<String, Object>) response.get("changes");
        assertEquals(toAccountId.longValue(), ((Number) changes.get("toShareAccountId")).longValue());
        assertEquals(20L, support.approvedShares(fromAccountId));
        assertEquals(15L, support.approvedShares(toAccountId));

        final Map<String, Object> transferOut = BankayoShareTestSupport.transactionOfType(support.shareAccount(fromAccountId),
                TRANSFERRED_OUT);
        final Map<String, Object> transferIn = BankayoShareTestSupport.transactionOfType(support.shareAccount(toAccountId), TRANSFERRED_IN);
        assertNotNull(transferOut);
        assertNotNull(transferIn);
        assertEquals(id(transferIn), id(transferOut.get("linkedTransactionId")));
        assertEquals(id(transferOut), id(transferIn.get("linkedTransactionId")));
    }

    @Test
    public void cannotTransferMoreSharesThanHeld() {
        final Long productId = support.createShareProduct();
        final Long fromAccountId = activeShareAccount(support.clientHelper.createClient(), productId, 25);
        final Long toAccountId = activeShareAccount(support.clientHelper.createClient(), productId, 10);

        assertRejected(fromAccountId, transfer(toAccountId, 100),
                "validation.msg.sharesaccount.cannot.be.redeemed.due.to.insufficient.shares");
        assertEquals(25L, support.approvedShares(fromAccountId));
    }

    @Test
    public void cannotTransferToTheSameAccount() {
        final Long productId = support.createShareProduct();
        final Long accountId = activeShareAccount(support.clientHelper.createClient(), productId, 25);

        assertRejected(accountId, transfer(accountId, 5), "validation.msg.sharesaccount.cannot.transfer.to.same.account");
    }

    @Test
    public void cannotTransferBetweenAccountsOfTheSameClient() {
        final Long productId = support.createShareProduct();
        final Long clientId = support.clientHelper.createClient();
        final Long fromAccountId = activeShareAccount(clientId, productId, 25);
        final Long toAccountId = activeShareAccount(clientId, productId, 10);

        assertRejected(fromAccountId, transfer(toAccountId, 5), "validation.msg.sharesaccount.transfer.must.be.between.different.clients");
    }

    @Test
    public void cannotTransferToAnAccountThatIsNotActive() {
        final Long productId = support.createShareProduct();
        final Long fromAccountId = activeShareAccount(support.clientHelper.createClient(), productId, 25);
        final Long toClientId = support.clientHelper.createClient();
        final Long toAccountId = support.createShareAccount(toClientId, productId, support.openSavingsAccount(toClientId), 10, DATE, false);
        support.approve(toAccountId, DATE); // approved but never activated

        assertRejected(fromAccountId, transfer(toAccountId, 5), "validation.msg.sharesaccount.transfer.to.account.not.active");
    }

    private Long activeShareAccount(final Long clientId, final Long productId, final long shares) {
        return support.createActiveShareAccount(clientId, productId, support.openSavingsAccount(clientId), shares, DATE);
    }

    private static Map<String, Object> transfer(final Long toAccountId, final long shares) {
        final Map<String, Object> request = new HashMap<>(BankayoShareTestSupport.sharesRequest(TRANSFER_DATE, shares, null));
        request.put("toShareAccountId", toAccountId);
        return request;
    }

    private void assertRejected(final Long fromAccountId, final Map<String, Object> request, final String expectedCode) {
        final CallFailedRuntimeException exception = fail(() -> support.shareApi.command(fromAccountId, "transfershares", request));
        assertEquals(expectedCode, errorGlobalisationCode(exception));
    }

    private static Long id(final Object transactionOrId) {
        if (transactionOrId instanceof Map<?, ?> transaction) {
            return ((Number) transaction.get("id")).longValue();
        }
        return transactionOrId == null ? null : ((Number) transactionOrId).longValue();
    }
}
