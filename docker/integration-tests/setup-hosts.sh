#!/bin/bash -e
# Adds/removes the loopback hostname aliases the integration-test compose
# stacks rely on, inside a marked block in /etc/hosts. The tests (run from the
# host - e.g. from an IDE) connect to services using the same hostnames the
# containers use to talk to each other; each compose file publishes the
# matching container ports to 127.0.0.1, so these aliases are what make
# "https://gateway-service:10010" resolve for a process running on the host.
#
# Safe to re-run: it only ever replaces its own marked block.
#
# Usage:
#   ./setup-hosts.sh add    apiml discoverable-client mock-services
#   ./setup-hosts.sh remove
#
# The hosts file can be overridden with HOSTS_FILE (useful for testing).

HOSTS_FILE="${HOSTS_FILE:-/etc/hosts}"
MARK_BEGIN="# >>> apiml integration-tests hosts (managed by docker/integration-tests/setup-hosts.sh) >>>"
MARK_END="# <<< apiml integration-tests hosts <<<"

action="$1"
shift || true

# Replaces the content of HOSTS_FILE, using sudo when the current user cannot write it.
replace_hosts() {
    local content="$1"
    if [ -w "${HOSTS_FILE}" ]; then
        cat "${content}" > "${HOSTS_FILE}"
    else
        sudo tee "${HOSTS_FILE}" < "${content}" > /dev/null
    fi
}

# Appends to HOSTS_FILE, using sudo when the current user cannot write it.
append_hosts() {
    local content="$1"
    if [ -w "${HOSTS_FILE}" ]; then
        cat "${content}" >> "${HOSTS_FILE}"
    else
        sudo tee -a "${HOSTS_FILE}" < "${content}" > /dev/null
    fi
}

remove_block() {
    if [ -f "${HOSTS_FILE}" ] && grep -qFx "${MARK_BEGIN}" "${HOSTS_FILE}" 2>/dev/null; then
        # Exact-line (string, not regex) matching: the markers contain slashes,
        # parentheses and angle brackets that a sed address pattern would interpret.
        local tmp
        tmp="$(mktemp)"
        awk -v begin="${MARK_BEGIN}" -v end="${MARK_END}" '
            $0 == begin { skip = 1; next }
            $0 == end { skip = 0; next }
            !skip
        ' "${HOSTS_FILE}" > "${tmp}"
        replace_hosts "${tmp}"
        rm -f "${tmp}"
    fi
}

case "${action}" in
    add)
        if [ "$#" -eq 0 ]; then
            echo "Usage: $0 add <hostname> [hostname...]" >&2
            exit 1
        fi
        remove_block
        tmp="$(mktemp)"
        {
            echo "${MARK_BEGIN}"
            for host in "$@"; do
                echo "127.0.0.1 ${host}"
            done
            echo "${MARK_END}"
        } > "${tmp}"
        append_hosts "${tmp}"
        rm -f "${tmp}"
        echo "Added: $*"
        ;;
    remove)
        remove_block
        echo "Removed the managed hosts block (if it was present)"
        ;;
    *)
        echo "Usage: $0 add <hostname> [hostname...] | remove" >&2
        exit 1
        ;;
esac
