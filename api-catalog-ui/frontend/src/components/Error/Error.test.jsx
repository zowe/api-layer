/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import * as enzyme from 'enzyme';
import { AjaxError } from 'rxjs/ajax';
import Error from './Error';
import { ApiError, MessageType } from '../../constants/error-constants';

describe('>>> Error component tests', () => {
    it('Should display the dialog and the error message for Api error', () => {
        const errorResponse = 'Could not determine error';
        const apiError = new ApiError('ABC123', 123, new MessageType(40, 'ERROR', 'E'), 'Bad stuff happened');
        const wrapper = enzyme.shallow(<Error errors={[apiError]} />);
        expect(wrapper.find('[data-testid="dialog-content"]').exists()).toEqual(true);
        expect(wrapper.find('[data-testid="dialog-content"]').children().text()).toBe(errorResponse);
    });

    it('Should display the dialog and the error message for Ajax error', () => {
        const errorResponse = '404 : An unexpected error occurred.';
        const ajaxError = new AjaxError(
            'API Error',
            {
                status: 404,
                response: { message: 'An unexpected error occurred.' },
                responseType: 'json',
            },
            null
        );
        const wrapper = enzyme.shallow(<Error errors={[ajaxError]} />);
        expect(wrapper.find('[data-testid="dialog-content"]').exists()).toEqual(true);
        expect(wrapper.find('[data-testid="dialog-content"]').children().text()).toBe(errorResponse);
    });

    it('Should not display the dialog if there are no errors', () => {
        const wrapper = enzyme.shallow(<Error errors={null} />);
        expect(wrapper.find('DialogBody').exists()).toEqual(false);
    });
});
