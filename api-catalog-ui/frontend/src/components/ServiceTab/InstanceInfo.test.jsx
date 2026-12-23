/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */
import { shallow } from 'enzyme';
import InstanceInfo from './InstanceInfo';

const selectedService = {
    serviceId: 'gateway',
    baseUrl: 'https://localhost:6000',
    apiId: {
        v1: 'zowe.apiml.gateway',
    },
};

describe('>>> InstanceInfo component tests', () => {
    it('Service with version v1', () => {
        selectedService.apis = {
            v1: { apiId: 'zowe.apiml.gateway' },
        };
        const tiles = [
            {
                activeServices: 1,
                hideServiceInfo: false,
            },
        ];
        const instanceInfo = shallow(
            <InstanceInfo
                service={selectedService}
                selectedVersion="v1"
                tiles={tiles}
            />
        );

        expect(instanceInfo.find('label').at(0).prop('children')).toEqual('Instance URL:');
        expect(instanceInfo.find('span').at(0).prop('children')).toEqual('https://localhost:6000');
        expect(instanceInfo.find('label').at(1).prop('children')).toEqual('API ID:');
        expect(instanceInfo.find('span').at(1).prop('children')).toEqual('zowe.apiml.gateway');
    });

    it('No selected version, use defaultApiVersion', () => {
        selectedService.apis = {
            v1: { apiId: 'zowe.apiml.gateway' },
        };
        selectedService.defaultApiVersion = ['v1'];
        const tiles = [{}];
        const instanceInfo = shallow(
            <InstanceInfo service={selectedService} tiles={tiles} />
        );

        expect(instanceInfo.find('span').at(1).prop('children')).toEqual('zowe.apiml.gateway');
    });

    it('No selected version and not set defaultApiVersion use key default', () => {
        selectedService.apis = {
            default: { apiId: 'zowe.apiml.gateway' },
        };
        selectedService.defaultApiVersion = null;
        const tiles = [{}];
        const instanceInfo = shallow(
            <InstanceInfo service={selectedService} tiles={tiles} />
        );

        expect(instanceInfo.find('span').at(1).prop('children')).toEqual('zowe.apiml.gateway');
    });

    it('shows the onboarding metadata API ML received for the service', () => {
        const service = {
            serviceId: 'zowejwt',
            baseUrl: 'https://localhost:10012',
            basePath: '/zowejwt/api/{api-version}',
            defaultApiVersion: 'v1',
            sso: true,
            ssoAllInstances: true,
            instances: ['STATIC-localhost:zowejwt:10012'],
            apis: { v1: { apiId: 'zowe.apiml.zowejwt', gatewayUrl: 'api/v1' } },
        };
        const instanceInfo = shallow(
            <InstanceInfo service={service} selectedVersion="v1" tiles={[{ hideServiceInfo: false }]} />
        );
        const text = (id) => instanceInfo.find(`#${id}`).prop('children');

        expect(text('instanceServiceId')).toEqual('zowejwt');
        expect(text('basePath')).toEqual('/zowejwt/api/{api-version}');
        expect(text('apiRoute')).toEqual('api/v1');
        expect(text('apiVersion')).toEqual('v1');
        expect(text('ssoSupport')).toEqual('Yes, all instances');
        expect(text('instanceCount')).toEqual(1);
    });

    it('distinguishes partial single sign-on support and omits absent metadata', () => {
        const service = {
            baseUrl: 'https://localhost:10012',
            sso: true,
            ssoAllInstances: false,
            apis: { default: { apiId: 'zowe.apiml.zowejwt' } },
        };
        const instanceInfo = shallow(
            <InstanceInfo service={service} tiles={[{ hideServiceInfo: false }]} />
        );

        expect(instanceInfo.find('#ssoSupport').prop('children')).toEqual('Yes, some instances');
        // nothing is rendered as "undefined" when the service did not provide the field
        expect(instanceInfo.find('#instanceServiceId')).toHaveLength(0);
        expect(instanceInfo.find('#basePath')).toHaveLength(0);
        expect(instanceInfo.find('#instanceCount')).toHaveLength(0);
    });

    it('reports no single sign-on when the service does not support it', () => {
        const service = { baseUrl: 'https://localhost:10012', sso: false, apis: { default: { apiId: 'x' } } };
        const instanceInfo = shallow(<InstanceInfo service={service} tiles={[{ hideServiceInfo: false }]} />);
        expect(instanceInfo.find('#ssoSupport').prop('children')).toEqual('No');
    });
});
