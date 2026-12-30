/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

import { connect } from 'react-redux';
import {
    deleteCategoryConfig,
    updateWizardData,
    validateInput,
    updateServiceId,
} from '../../../actions/wizard-actions';
import { useCachedContainerTiles } from '../../../features/catalog/catalogQueries';
import WizardInputs from './WizardInputs';

const mapStateToProps = (state) => ({
    inputData: state.wizardReducer.inputData,
});

const mapDispatchToProps = {
    updateWizardData,
    deleteCategoryConfig,
    validateInput,
    updateServiceId,
};

const ConnectedWizardInputs = connect(mapStateToProps, mapDispatchToProps)(WizardInputs);

/**
 * The wizard's tile choices come from the cached catalog tiles (owned by TanStack Query); this
 * narrow adapter stops existing once the wizard migrates in the administration milestone.
 */
function WizardInputsContainer(props) {
    const tiles = useCachedContainerTiles();
    return <ConnectedWizardInputs {...props} tiles={tiles} />;
}

export default WizardInputsContainer;
