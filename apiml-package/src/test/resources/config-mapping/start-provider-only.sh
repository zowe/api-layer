#!/bin/sh
# Fixture for apiml-package/src/test/config_mapping_test.bats:
# maps only apiml.security.auth.provider.
# ZWE_configs_comment_only_variable must be ignored by the checker.
cat <<'EOF_FIXTURE_HEREDOC'
ZWE_heredoc_only_variable
EOF_FIXTURE_HEREDOC
java \
    -Dapiml.security.auth.provider=${ZWE_configs_apiml_security_auth_provider:-zosmf} \
    -jar app.jar
