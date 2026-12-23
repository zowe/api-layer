#!/bin/sh
# Fixture for apiml-package/src/test/config_mapping_test.bats:
# reads a ZWE_configs_* variable that has no schema leaf.
java \
    -Dapiml.service.unknown=${ZWE_configs_apiml_service_unknownLeaf:-} \
    -jar app.jar
