# APIML Images

All images include 2 Linux Distributions:

- Ubuntu
- Red Hat UBI

Each image supports both `amd64` and `s390x` CPU architectures.

## APIML Image

Image `zowe-docker-release.jfrog.io/ompzowe/apiml:3` runs the API Mediation Layer as a
single service (modulith). It should be able to run with minimal environment variables:

- `ZWE_configs_certificate_keystore_file`: path to keystore.
- `ZWE_configs_certificate_keystore_alias`: certificate alias stored in keystore.
- `ZWE_configs_certificate_keystore_password`: password of your keystore.
- `ZWE_configs_certificate_truststore_file`: path to truststore.
- `ZWE_configs_certificate_truststore_password`: password of your truststore.
- `CMMN_LB`: set to `apiml-common-lib/bin/api-layer-lite-lib-all.jar`
- `ZWE_zowe_workspaceDirectory`: set to `/component`

Review the [APIML package start script](../apiml-package/src/main/resources/bin/start.sh) to see other environment variables that can be set.

Example commands:

```
# pull image
docker pull zowe-docker-release.jfrog.io/ompzowe/apiml:3
# start container
docker run -it --rm -p 10010:10010 -p 10011:10011 \
    -v $(pwd)/keystore:/home/zowe/keystore \
    -e ZWE_configs_certificate_keystore_file=/home/zowe/keystore/service/service.keystore.p12 \
    -e ZWE_configs_certificate_keystore_alias=localhost \
    -e ZWE_configs_certificate_keystore_password=password \
    -e ZWE_configs_certificate_truststore_file=/home/zowe/keystore/service/service.truststore.p12 \
    -e ZWE_configs_certificate_truststore_password=password \
    -e CMMN_LB=apiml-common-lib/bin/api-layer-lite-lib-all.jar \
    -e ZWE_zowe_workspaceDirectory=/component \
    zowe-docker-release.jfrog.io/ompzowe/apiml:3
```
