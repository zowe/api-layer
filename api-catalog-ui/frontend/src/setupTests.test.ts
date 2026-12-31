/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { getConfig } from '@testing-library/react';

describe('jest setup', () => {
    test('gives asynchronous queries enough time for the first load of a lazy chunk', () => {
        expect(getConfig().asyncUtilTimeout).toBeGreaterThanOrEqual(5000);
    });
});
