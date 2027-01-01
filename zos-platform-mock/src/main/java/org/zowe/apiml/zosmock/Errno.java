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

/**
 * z/OS UNIX System Services errno values and reason codes returned by the mocked platform services.
 * <p>
 * The errno numbers and the low-order halves of the reason codes (errno2) are the documented z/OS values.
 * The high-order half of errno2 identifies the issuing module on a real system; the mock uses the
 * placeholder {@link #ERRNO2_MODULE_PLACEHOLDER} until reference values are captured from a real system.
 */
public enum Errno {

    EACCES(111, "EDC5111I Permission denied."),
    EINVAL(121, "EDC5121I Invalid argument."),
    ENOSYS(134, "EDC5134I Function not implemented."),
    EPERM(139, "EDC5139I Operation not permitted."),
    ESRCH(143, "EDC5143I No such process."),
    EMVSERR(157, "EDC5157I An internal error has occurred."),
    EMVSSAFEXTRERR(163, "EDC5163I SAF/RACF extract error."),
    EMVSSAF2ERR(164, "EDC5164I SAF/RACF error."),
    EMVSEXPIRE(168, "EDC5168I Password has expired."),
    EMVSPASSWORD(169, "EDC5169I Password is invalid.");

    /** Placeholder for the module identifier in the high-order half of errno2. */
    public static final int ERRNO2_MODULE_PLACEHOLDER = 0x0BAD0000;

    /** JRSAFResourceUndefined: the resource is not defined to the security product. */
    public static final int JR_SAF_RESOURCE_UNDEFINED = ERRNO2_MODULE_PLACEHOLDER | 0x00CF;
    /** JRNoResourceAccess: the user does not have the requested access to the resource. */
    public static final int JR_NO_RESOURCE_ACCESS = ERRNO2_MODULE_PLACEHOLDER | 0x00D9;
    /** JRSAFNoUser: the user ID is not defined to the security product. */
    public static final int JR_SAF_NO_USER = ERRNO2_MODULE_PLACEHOLDER | 0x00F9;
    /** JRSAFInternal: an internal error occurred in the security product. */
    public static final int JR_SAF_INTERNAL = ERRNO2_MODULE_PLACEHOLDER | 0x00FE;

    private final int number;
    private final String message;

    Errno(int number, String message) {
        this.number = number;
        this.message = message;
    }

    public int number() {
        return number;
    }

    public String message() {
        return message;
    }

}
