/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { render, screen } from '@testing-library/react';
import Spinner from './Spinner';

describe('>>> Spinner component tests', () => {
    it('should display spinner if isLoading is true', () => {
        render(<Spinner isLoading />);
        expect(screen.getByTestId('spinner')).toHaveStyle({ display: 'block' });
    });
    it('should hide spinner if isLoading is false', () => {
        render(<Spinner isLoading={false} />);
        expect(screen.getByTestId('spinner')).toHaveStyle({ display: 'none' });
    });
});
