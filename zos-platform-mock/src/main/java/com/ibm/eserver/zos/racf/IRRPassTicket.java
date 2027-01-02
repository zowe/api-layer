/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package com.ibm.eserver.zos.racf;

import org.zowe.apiml.zosmock.PassTicketEngine;
import org.zowe.apiml.zosmock.Scenario;
import org.zowe.apiml.zosmock.ZosMock;

/**
 * Test double of the class delivered in {@code IRRRacf.jar} on z/OS. It answers from the scenario of the
 * z/OS platform mock.
 */
public class IRRPassTicket {

    public String generate(String userid, String applid) throws IRRPassTicketGenerationException {
        PassTicketEngine engine = ZosMock.get().passTickets();
        Scenario.ReturnCodes failure = engine.checkGeneration(applid);
        if (failure != null) {
            throw new IRRPassTicketGenerationException(failure.saf(), failure.racf(), failure.reason());
        }
        return engine.generate(userid, applid);
    }

    public void evaluate(String userid, String applid, String passTicket) throws IRRPassTicketEvaluationException {
        Scenario.ReturnCodes failure = ZosMock.get().passTickets().evaluate(userid, applid, passTicket);
        if (failure != null) {
            throw new IRRPassTicketEvaluationException(failure.saf(), failure.racf(), failure.reason());
        }
    }

}
