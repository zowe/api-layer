/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { Component } from 'react';
import '../BigShield/BigShield.css';

export default class Shield extends Component {
    constructor(props) {
        super(props);
        this.state = {
            error: false,
        };
    }

    componentDidCatch() {
        this.setState({
            error: true,
        });
    }

    render() {
        const { title } = this.props;
        if (this.state.error) {
            return (
                <div style={{ width: '40%' }}>
                    <h4 style={{ color: 'var(--apiml-danger)' }}>{title}</h4>
                    <p>An error has occurred. Please refer to the browser console or contact your administrator for details.</p>
                </div>
            );
        }
        return this.props.children;
    }
}
