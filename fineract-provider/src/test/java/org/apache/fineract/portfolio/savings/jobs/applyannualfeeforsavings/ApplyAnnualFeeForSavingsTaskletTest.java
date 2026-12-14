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
package org.apache.fineract.portfolio.savings.jobs.applyannualfeeforsavings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.portfolio.savings.data.SavingsAccountAnnualFeeData;
import org.apache.fineract.portfolio.savings.exception.InsufficientAccountBalanceException;
import org.apache.fineract.portfolio.savings.service.SavingsAccountChargeReadPlatformService;
import org.apache.fineract.portfolio.savings.service.SavingsAccountWritePlatformService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

class ApplyAnnualFeeForSavingsTaskletTest {

    private SavingsAccountChargeReadPlatformService chargeReadPlatformService;
    private SavingsAccountWritePlatformService writePlatformService;
    private ApplyAnnualFeeForSavingsTasklet tasklet;

    private final SavingsAccountAnnualFeeData first = SavingsAccountAnnualFeeData.instance(1L, 10L, "ACC1", null);
    private final SavingsAccountAnnualFeeData second = SavingsAccountAnnualFeeData.instance(2L, 20L, "ACC2", null);
    private final SavingsAccountAnnualFeeData third = SavingsAccountAnnualFeeData.instance(3L, 30L, "ACC3", null);

    @BeforeEach
    void setUp() {
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, "default", "Default", "Asia/Kolkata", null));
        chargeReadPlatformService = mock(SavingsAccountChargeReadPlatformService.class);
        writePlatformService = mock(SavingsAccountWritePlatformService.class);
        tasklet = new ApplyAnnualFeeForSavingsTasklet(chargeReadPlatformService, writePlatformService);
        when(chargeReadPlatformService.retrieveChargesWithAnnualFeeDue()).thenReturn(List.of(first, second, third));
    }

    @AfterEach
    void tearDown() {
        ThreadLocalContextUtil.reset();
    }

    @Test
    void execute_skipsInsufficientBalanceAccountsAndAppliesTheRest() throws Exception {
        doThrow(new InsufficientAccountBalanceException("transactionAmount", BigDecimal.ONE, null, BigDecimal.TEN))
                .when(writePlatformService).applyAnnualFee(1L, 10L);
        doThrow(new PlatformApiDataValidationException(List.of(ApiParameterError.parameterError(
                "validation.msg.savingsaccount.savingsAccountTransactionType.payCharge.results.in.balance.going.negative",
                "Failed data validation.", ".")))).when(writePlatformService).applyAnnualFee(2L, 20L);

        RepeatStatus status = tasklet.execute(mock(StepContribution.class), mock(ChunkContext.class));

        assertEquals(RepeatStatus.FINISHED, status);
        verify(writePlatformService).applyAnnualFee(1L, 10L);
        verify(writePlatformService).applyAnnualFee(2L, 20L);
        verify(writePlatformService).applyAnnualFee(3L, 30L);
    }

    @Test
    void execute_continuesAfterUnexpectedFailure() throws Exception {
        doThrow(new IllegalStateException("boom")).when(writePlatformService).applyAnnualFee(2L, 20L);

        RepeatStatus status = tasklet.execute(mock(StepContribution.class), mock(ChunkContext.class));

        assertEquals(RepeatStatus.FINISHED, status);
        verify(writePlatformService).applyAnnualFee(3L, 30L);
    }
}
