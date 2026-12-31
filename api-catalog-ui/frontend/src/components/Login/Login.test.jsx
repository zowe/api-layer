/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { render, screen, fireEvent, cleanup } from '@testing-library/react';
import '@testing-library/jest-dom';
import Login from './Login';

const mockNavigate = jest.fn();
jest.mock('react-router', () => {
    return {
        __esModule: true,
        ...jest.requireActual('react-router'),
        useNavigate: () => mockNavigate,
    };
});
describe('>>> Login page component tests', () => {

    beforeEach(() => {
        global.fetch = jest.fn().mockImplementation(() =>
            Promise.resolve({
                ok: true,
                json: () => Promise.resolve([])
            })
        );
    });

    afterEach(() => {
        global.fetch.mockRestore();
    });

    it('should display password update form', () => {
        render(
            <Login
                authentication={{
                    error: {
                        messageNumber: 'ZWEAT412E',
                        messageType: 'ERROR',
                        messageContent: 'Some error',
                    },
                    expired: true,
                }}
            />
        );
        const newPassInput = screen.getByTestId('newPassword');
        const repeatNewPassword = screen.getByTestId('repeatNewPassword');
        expect(newPassInput).toBeInTheDocument();
        expect(repeatNewPassword).toBeInTheDocument();
    });

    it('should display password validation error', () => {
        render(
            <Login
                authentication={{
                    error: {
                        messageNumber: 'ZWEAT604E',
                        messageType: 'ERROR',
                        messageContent: 'Some error',
                    },
                    expired: true,
                }}
            />
        );
        const newPassInput = screen.getByText('Passwords do not match');
        expect(newPassInput).toBeInTheDocument();
    });

    it('should display account suspended warning ', () => {
        render(
            <Login
                authentication={{
                    error: {
                        messageNumber: 'ZWEAT414E',
                        messageType: 'ERROR',
                        messageContent: 'Some error',
                    },
                }}
            />
        );
        const suspendedBtn = screen.getByTestId('suspendedBackToLogin');
        expect(suspendedBtn).toBeInTheDocument();
    });

    it('should return to login ', () => {
        const backToLoginMock = jest.fn();
        render(
            <Login
                returnToLogin={backToLoginMock}
                authentication={{
                    error: {
                        messageNumber: 'ZWEAT414E',
                        messageType: 'ERROR',
                        messageContent: 'Some error',
                    },
                }}
            />
        );
        const suspendedBtn = screen.getByTestId('suspendedBackToLogin');
        fireEvent.click(suspendedBtn);
        expect(backToLoginMock).toHaveBeenCalled();
    });

    it('should submit username and password input', () => {
        const loginMock = jest.fn();
        render(<Login login={loginMock} authentication={true} />);
        const password = screen.getByTestId('password');
        fireEvent.change(password, { target: { value: 'password' } });
        const username = screen.getByTestId('username');
        fireEvent.change(username, { target: { value: 'user' } });
        const submit = screen.getByText('LOG IN');
        fireEvent.click(submit);
        expect(loginMock).toBeCalled();
    });

    it('should not call login when username and password are empty', () => {
        const loginMock = jest.fn();
        render(<Login login={loginMock} authentication={true} />);

        fireEvent.click(screen.getByTestId('submit'));

        expect(screen.getByTestId('submit')).toBeEnabled();
        expect(loginMock).not.toHaveBeenCalled();
    });

    it('should enable login button if username and password are populated', () => {
        const loginMock = jest.fn();
        render(<Login login={loginMock} authentication={true} />);

        fireEvent.change(screen.getByTestId('username'), { target: { value: 'user' } });
        fireEvent.change(screen.getByTestId('password'), { target: { value: 'password' } });

        const button = screen.getByTestId('submit');
        expect(button).toBeEnabled();
        fireEvent.click(button);
        expect(loginMock).toHaveBeenCalledWith(
            { username: 'user', password: 'password' },
            expect.anything()
        );
    });

    it('should render form', () => {
        render(<Login authentication={true} />);

        expect(screen.getByTestId('login-form')).toBeInTheDocument();
        expect(screen.getByTestId('username')).toBeInTheDocument();
        expect(screen.getByTestId('password')).toBeInTheDocument();
    });

    it('should display a credentials failure message', () => {
        render(
            <Login
                authentication={{
                    error: {
                        messageType: 'ERROR',
                        messageNumber: 'ZWEAS120E',
                        messageContent:
                            "Authentication problem: 'Invalid Credentials' for URL '/apicatalog/auth/login'",
                        messageKey: 'org.zowe.apiml.security.invalidUsername',
                    },
                }}
            />
        );
        expect(screen.getByText('Invalid Credentials')).toBeInTheDocument();
    });

    it('should display a 401 failure message', () => {
        render(
            <Login
                authentication={{
                    onCompleteHandling: jest.fn(),
                    sessionOn: true,
                    error: {
                        status: 401,
                    },
                }}
            />
        );
        expect(screen.getByText('(ZWEAS102E) Session has expired, please login again')).toBeInTheDocument();
    });

    it('should display a 500 failure message', () => {
        render(
            <Login
                authentication={{
                    error: {
                        status: 500,
                    },
                }}
            />
        );
        expect(screen.getByText('(ZWEAS100E) A generic failure occurred while authenticating')).toBeInTheDocument();
    });

    it('should disable button and show spinner when request is being resolved', () => {
        const authentication = {loginSuccess: false}
        render(<Login isFetching authentication={authentication} />);

        expect(screen.getByTestId('submit')).toBeInTheDocument();
        expect(screen.getByTestId('spinner')).toBeInTheDocument();
    });

    it('should display UI errorMessage only when authentication reports an error', () => {
        const { container } = render(<Login authentication={true} />);
        expect(container.querySelector('#error-message')).toBeNull();

        cleanup();
        render(
            <Login
                authentication={{
                    error: {
                        messageType: 'ERROR',
                        messageNumber: 'ZWEAS120E',
                        messageContent:
                            "Authentication problem: 'Invalid Credentials' for URL '/apicatalog/auth/login'",
                        messageKey: 'org.zowe.apiml.security.invalidUsername',
                    },
                }}
            />
        );
        expect(document.getElementById('error-message')).toBeInTheDocument();
    });

    it('should track keydown event on capslock', () => {

        render(<Login authentication={true}/>);

        const password = screen.getByTestId('password');
        fireEvent.keyDown(password, { key: 'A', modifierCapsLock: true });

        expect(screen.getByText('Caps Lock is ON!')).toBeInTheDocument();
    });

    it('should track keyup event on capslock', () => {
        render(<Login authentication={true}/>);

        const password = screen.getByTestId('password');
        fireEvent.keyUp(password, { key: 'A', modifierCapsLock: true });

        expect(screen.getByText('Caps Lock is ON!')).toBeInTheDocument();
    });
});
