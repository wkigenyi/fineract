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
package org.apache.fineract.integrationtests.client.feign.helpers;

import feign.Headers;
import feign.Param;
import feign.RequestLine;
import java.util.Map;

/**
 * bankayo share account operations that the generated client does not model: settling purchases and redemptions through
 * the linked savings account ({@code useSavings}) and transferring shares between clients
 * ({@code command=transfershares}). Requests and responses are plain maps so the tests do not depend on bankayo-only
 * fields (useSavings, linkedTransactionId) being present in the generated models.
 */
@Headers({ "Accept: application/json", "Content-Type: application/json" })
public interface BankayoShareAccountApi {

    @RequestLine("POST /v1/accounts/share")
    Map<String, Object> createShareAccount(Map<String, Object> request);

    @RequestLine("POST /v1/accounts/share/{accountId}?command={command}")
    Map<String, Object> command(@Param("accountId") Long accountId, @Param("command") String command, Map<String, Object> request);

    @RequestLine("GET /v1/accounts/share/{accountId}")
    Map<String, Object> retrieveShareAccount(@Param("accountId") Long accountId);
}
