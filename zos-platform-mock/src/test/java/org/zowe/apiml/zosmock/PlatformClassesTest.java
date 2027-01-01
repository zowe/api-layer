/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.zosmock;

import com.ibm.eserver.zos.racf.IRRPassTicket;
import com.ibm.eserver.zos.racf.IRRPassTicketEvaluationException;
import com.ibm.eserver.zos.racf.IRRPassTicketGenerationException;
import com.ibm.jzos.Rauditx;
import com.ibm.jzos.RauditxException;
import com.ibm.jzos.ZUtil;
import com.ibm.os390.security.PlatformAccessControl;
import com.ibm.os390.security.PlatformReturned;
import com.ibm.os390.security.PlatformUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlatformClassesTest {

    @TempDir
    Path directory;

    @BeforeEach
    void setUp() {
        TestScenario.activate(directory, TestScenario.SCENARIO);
    }

    @AfterEach
    void tearDown() {
        TestScenario.deactivate();
    }

    @Test
    void platformUserReturnsNullOnSuccessAndTheErrnoOnFailure() {
        assertNull(PlatformUser.authenticate("USER", "validPassword"));

        PlatformReturned returned = PlatformUser.authenticate("USER", "wrong");
        assertFalse(returned.success);
        assertEquals(-1, returned.rc);
        assertEquals(111, returned.errno);
        assertEquals("EDC5111I Permission denied.", returned.errnoMsg);
        assertThat(returned.toString(), containsString("errno=111"));

        assertNull(PlatformUser.changePassword("USER", "validPassword", "newPassword1"));
        assertEquals(169, PlatformUser.changePassword("USER", "newPassword1", "newPassword1").errno);
    }

    @Test
    void platformAccessControlReturnsNullOnSuccessAndTheReasonOnFailure() {
        assertNull(PlatformAccessControl.checkPermission("USER", "ZOWE", "APIML.SERVICES", PlatformAccessControl.UPDATE));

        PlatformReturned returned = PlatformAccessControl.checkPermission("USER", "ZOWE", "APIML.SERVICES", PlatformAccessControl.ALTER);
        assertEquals(139, returned.errno);
        assertEquals(0x00d9, returned.errno2 & 0xffff);
        assertEquals(Errno.ERRNO2_MODULE_PLACEHOLDER, returned.errno2 & 0xffff0000);
    }

    @Test
    void passTicketsAreGeneratedAndEvaluated() throws Exception {
        IRRPassTicket irrPassTicket = new IRRPassTicket();
        String ticket = irrPassTicket.generate("USER", "ZOWEAPPL");

        assertDoesNotThrow(() -> irrPassTicket.evaluate("USER", "ZOWEAPPL", ticket));

        IRRPassTicketEvaluationException replayed = assertThrows(IRRPassTicketEvaluationException.class,
            () -> irrPassTicket.evaluate("USER", "ZOWEAPPL", ticket));
        assertEquals(List.of(8, 16, 32), List.of(replayed.getSafRc(), replayed.getRacfRc(), replayed.getRacfRsn()));

        IRRPassTicketGenerationException undefined = assertThrows(IRRPassTicketGenerationException.class,
            () -> irrPassTicket.generate("USER", "NOAPPL"));
        assertEquals(List.of(8, 16, 28), List.of(undefined.getSafRc(), undefined.getRacfRc(), undefined.getRacfRsn()));
    }

    @Test
    void zUtilAnswersFromTheScenario() {
        assertEquals("STCUSER", ZUtil.getCurrentUser());
        assertEquals("ZWE1AG", ZUtil.getCurrentJobname());
        assertEquals("STC00001", ZUtil.getCurrentJobId());
        assertEquals("TEST1", ZUtil.substituteSystemSymbols("&SYSNAME."));
        assertEquals("TESTPLEX-QA", ZUtil.substituteSystemSymbols("&SYSPLEX.-&ENVIRON.", true));
        assertEquals("M1 MCK1 030100", ZUtil.substituteSystemSymbols("&SYSCLONE. &SMFID. &OSLEVEL."));
        assertEquals("&UNKNOWN. stays", ZUtil.substituteSystemSymbols("&UNKNOWN. stays"));
        assertEquals((int) ProcessHandle.current().pid(), ZUtil.getPid());
        assertNull(ZUtil.getCurrentStepname());
        assertNull(ZUtil.getCurrentProcStepname());
        assertNull(ZUtil.getCurrentTsoPrefix());
    }

    @Test
    void zUtilCoversTheRestOfTheJzosSurface() throws IOException {
        assertEquals("IBM-1047", ZUtil.getDefaultPlatformEncoding());
        assertEquals("IBM-1047", ZUtil.getCodePageCurrentLocale());
        assertEquals(System.getenv().size(), ZUtil.environ().length);
        assertEquals(System.getenv().size(), ZUtil.getEnvironment().size());
        assertEquals(System.getenv("PATH"), ZUtil.getEnv("PATH"));
        assertThat(ZUtil.formatStackTrace(new IllegalStateException("boom")), containsString("boom"));
        assertNotNull(ZUtil.getJavaVersionInfo());
        assertEquals(ZUtil.getJzosJarVersion(), ZUtil.getJzosDllVersion());
        assertTrue(ZUtil.getCurrentTimeMicros() > 0);
        assertTrue(ZUtil.getCpuTimeMicros() >= 0);
        assertTrue(ZUtil.getPPid() >= 0);
        assertEquals(8, ZUtil.getTodClock().length);
        assertEquals(16, ZUtil.getTodClockExtended().length);
        assertEquals(0, ZUtil.peekOSMemory(0L, 4));
        assertFalse(ZUtil.redirectStandardStreams("IBM-1047", true));
        ZUtil.setLoggingLevel(2);
        assertEquals(2, ZUtil.getLoggingLevel());
        ZUtil.setLoggingLevel(0);
        assertDoesNotThrow(() -> {
            ZUtil.getTodClock(new byte[8]);
            ZUtil.getTodClockExtended(new byte[16]);
            ZUtil.logDiagnostic(1, "not logged");
            ZUtil.peekOSMemory(0L, new byte[4]);
            ZUtil.peekOSMemory(0L, new byte[4], 0, 4);
            ZUtil.redirectStandardStreams();
            ZUtil.setDefaultPlatformEncoding("IBM-1047");
            ZUtil.setEnv("NAME", "value");
            ZUtil.touch();
        });

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ZUtil.newEncodedPrintStream(output, true).print("a");
        ZUtil.newEncodedPrintStream(output, true, "UTF-8").print("b");
        ZUtil.newEncodedPrintStream(output, true, "UTF-8", false).print("c");
        ZUtil.newEncodedPrintStream(output, true, "UTF-8", true).print("d");
        assertEquals("abcd", output.toString(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> ZUtil.newEncodedPrintStream(output, true, "no-such-encoding"));
    }

    @Test
    void auditRecordsAreKeptAndWrittenToTheFile() throws IOException {
        Path auditFile = directory.resolve("audit.jsonl");
        TestScenario.activate(directory, "audit:\n    file: " + auditFile + "\n");

        Rauditx rauditx = new Rauditx();
        rauditx.setAttributes(1L);
        rauditx.setEventSuccess();
        rauditx.setEventFailure();
        rauditx.setAuthorizationEvent();
        rauditx.setAuthenticationEvent();
        rauditx.setAlwaysLogSuccesses();
        rauditx.setNeverLogSuccesses();
        rauditx.setAlwaysLogFailures();
        rauditx.setNeverLogFailures();
        rauditx.setCheckWarningMode();
        rauditx.setRacfClass("ZOWE");
        rauditx.setComponent("ZOWE");
        rauditx.setEvent(2);
        rauditx.setFmid("AZWE001");
        rauditx.setIgnoreSuccessWithNoAuditLogRecord(true);
        rauditx.setLinkValue(new byte[] {'a'});
        rauditx.setLinkValue("link");
        rauditx.setLogString("say \"hi\"\n\ttab \\ \u0001");
        rauditx.setQualifier(1);
        rauditx.setResource("APIML.SERVICES");
        rauditx.setSubtype(2);
        rauditx.addMessageSegment("segment");
        rauditx.addRelocateSection(103, "USER");
        rauditx.addRelocateSection(107, new byte[] {'S', 'R', 'C'});
        rauditx.issue();

        List<Map<String, Object>> records = ZosMock.get().audit().records();
        assertEquals(1, records.size());
        Map<String, Object> auditRecord = records.get(0);
        assertEquals("FAILURE", auditRecord.get("result"));
        assertEquals("AUTHENTICATION", auditRecord.get("type"));
        assertEquals("NEVER", auditRecord.get("logSuccesses"));
        assertEquals(List.of("segment"), auditRecord.get("messageSegments"));
        assertEquals(List.of(Map.of("type", 103, "data", "USER"), Map.of("type", 107, "data", "SRC")),
            auditRecord.get("relocateSections"));

        String line = Files.readString(auditFile).trim();
        assertThat(line, containsString("\"fmid\":\"AZWE001\""));
        assertThat(line, containsString("\"relocateSections\":[{\"type\":103,\"data\":\"USER\"}"));
        assertThat(line, containsString("\"logString\":\"say \\\"hi\\\"\\n\\ttab \\\\ \\u0001\""));
        assertThat(line, containsString("\"ignoreSuccessWithNoAuditLogRecord\":true"));
    }

    @Test
    void smfRecordsAreKeptInTheAuditLog() {
        ZUtil.smfRecord(83, 2, "data".getBytes(StandardCharsets.ISO_8859_1));

        assertEquals(Map.of("type", "SMF", "smfType", 83, "subtype", 2, "data", "data"),
            ZosMock.get().audit().records().get(0));
    }

    @Test
    void auditRequestsFailWithTheInjectedReturnCodes() {
        TestScenario.activate(directory, "audit:\n    failWith: { saf: 8, racf: 8, reason: 4 }\n");

        RauditxException exception = assertThrows(RauditxException.class, () -> new Rauditx().issue());

        assertEquals(List.of(8, 8, 4),
            List.of(exception.getSafReturnCode(), exception.getRacfReturnCode(), exception.getRacfReasonCode()));
        assertTrue(ZosMock.get().audit().records().isEmpty());
    }

}
