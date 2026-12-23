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
import WizardDialog from './WizardDialog';
import {
    changeWizardCategory,
    nextWizardCategory,
    wizardToggleDisplay,
    createYamlObject,
    validateInput,
    updateWizardData,
    updateUploadedYamlTitle,
} from '../../actions/wizard-actions';
import { refreshedStaticApi } from '../../actions/refresh-static-apis-actions';
import {
    assertAuthorization,
    sendYAML,
    notifyError,
    notifyInvalidYamlUpload,
} from '../../actions/wizard-fetch-actions';

const mapStateToProps = (state) => ({
    wizardIsOpen: state.wizardReducer.wizardIsOpen,
    enablerName: state.wizardReducer.enablerName,
    selectedCategory: state.wizardReducer.selectedCategory,
    yamlObject: state.wizardReducer.yamlObject,
    navsObj: state.wizardReducer.navsObj,
    serviceId: state.wizardReducer.serviceId,
    userCanAutoOnboard: state.wizardReducer.userCanAutoOnboard,
    inputData: state.wizardReducer.inputData,
    uploadedYamlTitle: state.wizardReducer.uploadedYamlTitle,
});
const mapDispatchToProps = {
    wizardToggleDisplay,
    refreshedStaticApi,
    assertAuthorization,
    changeWizardCategory,
    nextWizardCategory,
    createYamlObject,
    validateInput,
    sendYAML,
    notifyError,
    updateWizardData,
    updateUploadedYamlTitle,
    notifyInvalidYamlUpload,
};
export default connect(mapStateToProps, mapDispatchToProps)(WizardDialog);
