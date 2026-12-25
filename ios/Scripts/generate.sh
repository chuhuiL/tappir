#!/usr/bin/env bash
# Writes PhoneAgent.xcodeproj from project.yml. Needs XcodeGen: brew install xcodegen
set -euo pipefail
cd "$(dirname "$0")/.."

# The name of the app is kept in one place, the strings of the shared screens.
strings=../ui/src/commonMain/composeResources/values/strings.xml
name=$(sed -n 's/.*<string name="app_name">\(.*\)<\/string>.*/\1/p' "$strings")
test -n "$name" || { echo "No app_name in $strings" >&2; exit 1; }
printf 'APP_NAME = %s\n' "$name" >Config/Name.xcconfig

xcodegen generate --spec project.yml
