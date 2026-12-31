/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { getConfig, screen } from '@testing-library/react';
import jestConfig from '../jest.config.js';

describe('jest setup', () => {
    test('gives asynchronous queries enough time for the first load of a lazy chunk', () => {
        expect(getConfig().asyncUtilTimeout).toBeGreaterThanOrEqual(5000);
    });

    test('keeps the per-test timeout above the asynchronous query timeout', () => {
        expect(jestConfig.testTimeout).toBeGreaterThan(getConfig().asyncUtilTimeout);
    });

    test('reports a missing element with the Testing Library message, not a jest timeout', async () => {
        await expect(screen.findByTestId('absent')).rejects.toThrow('Unable to find an element');
    });
});
