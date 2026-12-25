// Every setting of the bench. All of them come from the environment, none is needed on a normal machine.
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';

const env = process.env;
const home = os.homedir();
export const EXE = process.platform === 'win32' ? '.exe' : '';

export const BENCH = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
export const REPO = path.resolve(BENCH, '..');
/** Everything the bench writes: logs, records, reports, built test apps. Ignored by git. */
export const OUT = path.resolve(env.BENCH_OUT || path.join(BENCH, 'out'));

export const SDK = env.ANDROID_HOME || env.ANDROID_SDK_ROOT ||
  (process.platform === 'win32' ? path.join(env.LOCALAPPDATA || path.join(home, 'AppData', 'Local'), 'Android', 'Sdk')
    : process.platform === 'darwin' ? path.join(home, 'Library', 'Android', 'sdk')
      : path.join(home, 'Android', 'Sdk'));
export const ADB = path.join(SDK, 'platform-tools', 'adb' + EXE);
export const EMULATOR = path.join(SDK, 'emulator', 'emulator' + EXE);
export const AVD_HOME = env.ANDROID_AVD_HOME || path.join(env.ANDROID_USER_HOME || path.join(home, '.android'), 'avd');

export const AVD = env.BENCH_AVD || 'phoneagent_bench';
/** The bench keeps away from 5554, where a developer's own emulator usually runs. */
export const PORT = Number(env.BENCH_PORT || 5580);
export const SNAPSHOT = env.BENCH_SNAPSHOT || 'clean_zh';
/** An image without the Play Store, because the checks need `adb root`. */
export const IMAGE = env.BENCH_IMAGE ||
  `system-images;android-36.1;google_apis;${process.arch === 'arm64' ? 'arm64-v8a' : 'x86_64'}`;

/** The app under test and its debug-only door. */
export const APP = {
  pkg: env.BENCH_APP || 'dev.phoneagent.app',
  service: env.BENCH_APP_SERVICE || '',      // package/class; empty: the only accessibility service of the package
  action: 'dev.phoneagent.DEBUG',
  tag: 'PADEBUG',
};
