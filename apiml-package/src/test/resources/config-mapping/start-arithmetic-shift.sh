#!/bin/sh
# Fixture for apiml-package/src/test/config_mapping_test.bats:
# the arithmetic shift below must not be read as a heredoc, so the mapping after it is seen.
# maps only apiml.security.auth.provider.
retries=$((1 << shift))
java \
    -Dapiml.security.auth.provider=${ZWE_configs_apiml_security_auth_provider:-zosmf} \
    -jar app.jar
