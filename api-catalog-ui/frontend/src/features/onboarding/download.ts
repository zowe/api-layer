/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

/** File name of a downloaded static definition: the service ID, or a generic name without one. */
export function definitionFileName(serviceId: string): string {
    const base = serviceId.trim().replace(/[^A-Za-z0-9._-]+/g, '_');
    return `${base === '' ? 'static-definition' : base}.yaml`;
}

/** Save text as a local file through a temporary object URL; nothing is sent to a server. */
export function downloadText(text: string, fileName: string, mimeType = 'application/yaml'): void {
    const url = URL.createObjectURL(new Blob([text], { type: mimeType }));
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName;
    document.body.appendChild(link);
    link.click();
    link.remove();
    // Revoke after the click has been handled, so the browser can still read the object URL.
    window.setTimeout(() => URL.revokeObjectURL(url), 0);
}
