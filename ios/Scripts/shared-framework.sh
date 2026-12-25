#!/usr/bin/env bash
# Builds PhoneAgentShared.framework, the shared Kotlin code.
#
#   ios/Scripts/shared-framework.sh             for the simulator, Debug
#   ios/Scripts/shared-framework.sh device      for an iPhone, Release
#
# Xcode runs it without an argument in every build and says by itself what it needs.
set -euo pipefail
cd "$(dirname "$0")/../.."
if [ -z "${JAVA_HOME:-}" ]; then JAVA_HOME=$(/usr/libexec/java_home -v 17); export JAVA_HOME; fi

if [ -n "${BUILT_PRODUCTS_DIR:-}" ]; then
    exec sh gradlew :ui:embedAndSignAppleFrameworkForXcode --console=plain -q
fi
if [ "${1:-simulator}" = device ]; then
    task=linkReleaseFrameworkIosArm64 made=iosArm64/releaseFramework
else
    task=linkDebugFrameworkIosSimulatorArm64 made=iosSimulatorArm64/debugFramework
fi
sh gradlew ":ui:$task" --console=plain
# Gradle ends green where it can't link, on every system but macOS. Only the file proves it.
test -f "ui/build/bin/$made/PhoneAgentShared.framework/PhoneAgentShared" || { echo "No framework in ui/build/bin/$made" >&2; exit 1; }
