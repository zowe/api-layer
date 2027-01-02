/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.product.zos;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;

@Component
@Slf4j
public class ZosSystemInformation {

    public static final String ZOS_JOB_ID = "zos.jobid";
    public static final String ZOS_JOB_NAME = "zos.jobname";
    public static final String ZOS_USER_ID = "zos.userid";
    public static final String ZOS_PID = "zos.pid";
    public static final String ZOS_SYSNAME = "zos.sysname";
    public static final String ZOS_SYSCLONE = "zos.sysclone";
    public static final String ZOS_SYSPLEX = "zos.sysplex";
    public static final String ZOS_SMF_ID = "zos.smfid";
    public static final String ZOS_ENVIRON = "zos.environ";
    public static final String OS_NAME = "os.name";

    private ZUtil zUtil;

    public static boolean isRunningOnZos() {
        return "z/OS".equals(System.getProperty(OS_NAME));
    }

    /**
     * @return information about the z/OS system and the job, or an empty map when it is not available
     */
    public Map<String, Object> get() {
        if (zUtil == null) {
            return Map.of();
        }
        return Map.of(
            ZOS_JOB_ID, zUtil.getCurrentJobId(),
            ZOS_JOB_NAME, zUtil.getCurrentJobname(),
            ZOS_USER_ID, zUtil.getCurrentUser(),
            ZOS_PID, zUtil.getPid(),
            ZOS_SYSNAME, getSystemSymbol("&SYSNAME."),
            ZOS_SYSCLONE, getSystemSymbol("&SYSCLONE."),
            ZOS_SYSPLEX, getSystemSymbol("&SYSPLEX."),
            ZOS_SMF_ID, getSystemSymbol("&SMFID."),
            ZOS_ENVIRON, getSystemSymbol("&ENVIRON.")
        );
    }

    private String getSystemSymbol(String systemSymbol) {
        if (systemSymbol == null) {
            return "";
        }
        var symbol = zUtil.substituteSystemSymbols(systemSymbol);

        return Optional.ofNullable(symbol)
            .filter(s -> !systemSymbol.equalsIgnoreCase(symbol))
            .orElse("");
    }

    @PostConstruct
    public void afterPropertiesSet() {
        if (isRunningOnZos()) {
            zUtil = Jzos.zUtil().orElse(null);
            if (zUtil == null) {
                log.warn("The class {} is not available, information about the z/OS system is not provided.", Jzos.ZUTIL_CLASS);
            }
        }
    }

}
