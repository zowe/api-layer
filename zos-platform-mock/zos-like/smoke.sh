#!/bin/sh
# Smoke test of an API ML instance started with zos-like/run.sh and the default scenario of the mock.
# It checks the behaviours that come from the platform: SAF login outcomes, native SAF authorization
# and PassTickets. Run it against a freshly started instance; the last step changes a password.
#
# Usage: smoke.sh <gateway url> <CA certificate> <client keystore .p12> <keystore password>
set -u

GATEWAY=${1:?gateway url}
CA=${2:?CA certificate}
KEYSTORE=${3:?client keystore}
KEYSTORE_PASSWORD=${4:?keystore password}

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
failures=0

expect() { # description, expected, actual
    if [ "$2" = "$3" ]; then
        echo "ok    $1: $3"
    else
        echo "FAIL  $1: expected '$2', got '$3'"
        failures=$((failures + 1))
    fi
}

login() { # json body -> "<http status> <message number>"
    status=$(curl -s -o "$WORK/body" -D "$WORK/headers" -w '%{http_code}' --cacert "$CA" -X POST \
        "$GATEWAY/gateway/api/v1/auth/login" -H 'Content-Type: application/json' -d "$1")
    echo "$status $(grep -o 'ZWE[A-Z]*[0-9]*E' "$WORK/body" | head -1)" | sed 's/ $//'
}

token() { # user id
    curl -s -o /dev/null -D - --cacert "$CA" -X POST "$GATEWAY/gateway/api/v1/auth/login" \
        -H 'Content-Type: application/json' -d "{\"username\":\"$1\",\"password\":\"validPassword\"}" \
        | grep -o 'apimlAuthenticationToken=[^;]*' | cut -d= -f2
}

check() { # token, resource, level -> http status
    curl -s -o /dev/null -w '%{http_code}' --cacert "$CA" -X POST "$GATEWAY/gateway/auth/check" \
        -H "Cookie: apimlAuthenticationToken=$1" -H 'Content-Type: application/json' \
        -d "{\"resourceClass\":\"ZOWE\",\"resourceName\":\"$2\",\"accessLevel\":\"$3\"}"
}

echo "SAF login (com.ibm.os390.security.PlatformUser)"
expect "valid password" "204" "$(login '{"username":"USER","password":"validPassword"}')"
expect "wrong password" "401 ZWEAT410E" "$(login '{"username":"USER","password":"wrong"}')"
expect "expired password" "401 ZWEAT412E" "$(login '{"username":"EXPIRED","password":"validPassword"}')"
expect "revoked user" "401 ZWEAT414E" "$(login '{"username":"REVOKED","password":"validPassword"}')"
expect "undefined user" "401 ZWEAT415E" "$(login '{"username":"NOBODY","password":"validPassword"}')"

echo "Native SAF authorization (com.ibm.os390.security.PlatformAccessControl)"
user=$(token USER)
reader=$(token READER)
user1=$(token USER1)
expect "USER has UPDATE, asks READ" "204" "$(check "$user" APIML.SERVICES READ)"
expect "USER has UPDATE, asks UPDATE" "204" "$(check "$user" APIML.SERVICES UPDATE)"
expect "USER has UPDATE, asks CONTROL" "401" "$(check "$user" APIML.SERVICES CONTROL)"
expect "READER has READ, asks READ" "204" "$(check "$reader" APIML.SERVICES READ)"
expect "READER has READ, asks UPDATE" "401" "$(check "$reader" APIML.SERVICES UPDATE)"
expect "USER1 has no permit" "401" "$(check "$user1" APIML.SERVICES READ)"
expect "undefined profile" "401" "$(check "$user" APIML.UNDEFINED READ)"
services() {
    curl -s -o /dev/null -w '%{http_code}' --cacert "$CA" "$GATEWAY/gateway/api/v1/services" \
        -H "Cookie: apimlAuthenticationToken=$1"
}
expect "service list with READ" "200" "$(services "$reader")"
expect "service list without a permit" "403" "$(services "$user1")"

echo "PassTickets (com.ibm.eserver.zos.racf.IRRPassTicket)"
openssl pkcs12 -in "$KEYSTORE" -passin "pass:$KEYSTORE_PASSWORD" -nodes -out "$WORK/client.pem" 2>/dev/null
ticket() { # application name -> "<http status> <ticket or message number>"
    status=$(curl -s -o "$WORK/body" -w '%{http_code}' --cacert "$CA" --cert "$WORK/client.pem" -X POST \
        "$GATEWAY/gateway/api/v1/auth/ticket" -H "Cookie: apimlAuthenticationToken=$user" \
        -H 'Content-Type: application/json' -d "{\"applicationName\":\"$1\"}")
    if grep -q '"ticket":"[A-Z0-9]\{8\}"' "$WORK/body"; then
        echo "$status ticket"
    else
        echo "$status $(grep -o 'ZWE[A-Z]*[0-9]*E' "$WORK/body" | head -1)"
    fi
}
expect "application with a PassTicket definition" "200 ticket" "$(ticket ZOWEAPPL)"
expect "application without a definition" "500 ZWEAG141E" "$(ticket NOAPPL)"

echo "Password change"
expect "change of an expired password" "204" "$(login '{"username":"EXPIRED","password":"validPassword","newPassword":"newPassword1"}')"
expect "login with the new password" "204" "$(login '{"username":"EXPIRED","password":"newPassword1"}')"
expect "the old password is rejected" "401 ZWEAT410E" "$(login '{"username":"EXPIRED","password":"validPassword"}')"

if [ "$failures" -gt 0 ]; then
    echo "$failures check(s) failed"
    exit 1
fi
echo "all checks passed"
