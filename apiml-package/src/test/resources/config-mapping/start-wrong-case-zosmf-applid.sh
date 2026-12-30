#!/bin/sh
# Fixture for apiml-package/src/test/config_mapping_test.bats:
# reads zOSMF.applId under a wrong-case name (the #4894 case, lower-case variant).
java \
    -Dapiml.security.zosmf.applid=${ZWE_zosmf_applid:-IZUDFLT} \
    -jar app.jar
