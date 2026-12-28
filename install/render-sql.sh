#!/bin/bash
# Render trusted seed templates for PostgreSQL with standard_conforming_strings on.
set -eu
: "${LOCATION:?}" "${CLIENT_VERSION:?}" "${CLIENT_APK:?}" "${ADMIN_EMAIL?}"
pattern='_(HMDM_BASE|HMDM_VERSION|HMDM_APK|ADMIN_EMAIL)_'
quote="'"
while IFS= read -r line || [[ -n "$line" ]]; do
    while [[ $line =~ $pattern ]]; do
        token=${BASH_REMATCH[0]}
        case "$token" in
            _HMDM_BASE_) value=$LOCATION ;;
            _HMDM_VERSION_) value=$CLIENT_VERSION ;;
            _HMDM_APK_) value=$CLIENT_APK ;;
            _ADMIN_EMAIL_) value=$ADMIN_EMAIL ;;
        esac
        printf '%s%s' "${line%%"$token"*}" "${value//$quote/$quote$quote}"
        line=${line#*"$token"}
    done
    printf '%s\n' "$line"
done
