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
package org.apache.fineract.portfolio.shareaccounts.refund.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.command.core.CommandDispatcher;
import org.apache.fineract.portfolio.shareaccounts.refund.command.ExtraSharePaymentReversalCommand;
import org.apache.fineract.portfolio.shareaccounts.refund.data.ExtraSharePaymentReversalRequest;
import org.apache.fineract.portfolio.shareaccounts.refund.data.ExtraSharePaymentReversalResponse;
import org.springframework.stereotype.Component;

/**
 * bankayo, one-off: gives back share payments that were taken from savings more than once, by reversing the extra
 * transfers on their own dates. Remove once the refunds are done.
 */
@Path("/v1/bankayo/share-refund")
@Component
@Tag(name = "Share Refund", description = "bankayo, one-off: reverse extra transfers from savings for share purchases")
@RequiredArgsConstructor
public class ExtraSharePaymentReversalApiResource {

    private final CommandDispatcher dispatcher;

    @POST
    @Path("reverse-extra-payments")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Reverse extra share payments", description = "Reverses the listed transfers from savings to share accounts. "
            + "Dry run unless dryRun is false. All or nothing.")
    public ExtraSharePaymentReversalResponse reverseExtraPayments(final ExtraSharePaymentReversalRequest request) {
        final var command = new ExtraSharePaymentReversalCommand();

        command.setPayload(request);

        final Supplier<ExtraSharePaymentReversalResponse> response = dispatcher.dispatch(command);

        return response.get();
    }
}
