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
package org.apache.fineract.portfolio.shareaccounts.refund.data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One extra payment to give back: a transfer from savings to a share account that no approved purchase accounts for.
 * Every field but the transfer id is a check: the transfer must match all of them, or the whole request is refused.
 */
@Builder
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExtraSharePaymentReversalItem implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long transferId;
    private Long savingsAccountId;
    private Long savingsTransactionId;
    private Long shareAccountId;
    private BigDecimal amount;
    /** yyyy-MM-dd */
    private String transactionDate;
}
