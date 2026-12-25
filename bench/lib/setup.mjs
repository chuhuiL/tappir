// Makes the test phone: an emulator of its own and the snapshot every run starts from.
// The phone speaks Chinese, has no lock screen, no animations and no welcome pages left.
import { promises as fs, existsSync } from 'node:fs';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { ADB, AVD, AVD_HOME, EMULATOR, IMAGE, SDK, SNAPSHOT } from './config.mjs';
import { Emu, sh } from './emu.mjs';
import { jdk } from './apk.mjs';
import { tapText } from './ui.mjs';

/** What is missing on this computer, each with the way to fix it. */
export async function doctor() {
  const out = [], node = Number(process.versions.node.split('.')[0]);
  const check = (what, ok, fix) => out.push({ what, ok, ...(ok ? {} : { fix }) });
  check('Node 20 or newer', node >= 20, 'install a current Node from https://nodejs.org');
  check('Android platform tools', existsSync(ADB), 'sdkmanager "platform-tools"   (set ANDROID_HOME if the SDK is somewhere else)');
  check('Android emulator', existsSync(EMULATOR), 'sdkmanager "emulator"');
  check(`System image ${IMAGE}`, existsSync(path.join(SDK, ...IMAGE.split(';'))), `sdkmanager "${IMAGE}"   (about 2 GB)`);
  if (existsSync(EMULATOR)) {
    const accel = await sh(EMULATOR, ['-accel-check'], { okCodes: Array.from({ length: 32 }, (_, i) => i) }).catch((e) => ({ stdout: e.message, code: 1 }));
    check('Hardware acceleration', accel.code === 0, `the emulator says: ${accel.stdout.trim().split('\n').slice(0, 3).join(' ')}`);
  }
  const javac = await sh(jdk('javac'), ['-version']).then((r) => Number((r.stdout + r.stderr).match(/\d+/)?.[0]), () => 0);
  check('JDK 17 or newer', javac >= 17, 'install a JDK and set JAVA_HOME to it; a runtime without javac is not enough');
  check(`Phone "${AVD}"`, existsSync(path.join(AVD_HOME, `${AVD}.avd`, 'config.ini')), 'node bench.mjs setup');
  check(`Snapshot "${SNAPSHOT}"`, existsSync(path.join(AVD_HOME, `${AVD}.avd`, 'snapshots', SNAPSHOT)), 'node bench.mjs setup');
  return out;
}

/** An AVD is two small text files, so no other tool is needed. Setup erases the phone, so it only ever touches one it made itself. */
export async function createPhone() {
  const dir = path.join(AVD_HOME, `${AVD}.avd`), [, target, tag, abi] = IMAGE.split(';'), mine = path.join(dir, 'made-by-bench');
  if (existsSync(mine)) return false;
  if (existsSync(dir)) throw new Error(`there is a phone "${AVD}" that the bench did not make, and setup would erase it; choose another name with BENCH_AVD`);
  if (!existsSync(path.join(SDK, ...IMAGE.split(';')))) throw new Error(`the system image is missing; install it with: sdkmanager "${IMAGE}"`);
  await fs.mkdir(dir, { recursive: true });
  const config = {
    'avd.ini.encoding': 'UTF-8', AvdId: AVD, 'avd.ini.displayname': AVD, 'PlayStore.enabled': 'no', target,
    'image.sysdir.1': `system-images/${target}/${tag}/${abi}/`, 'tag.id': tag, 'abi.type': abi, 'hw.cpu.arch': abi === 'arm64-v8a' ? 'arm64' : abi,
    'hw.cpu.ncore': 4, 'hw.ramSize': '4096M', 'vm.heapSize': '228M', 'disk.dataPartition.size': '6G', 'sdcard.size': '512M',
    'hw.lcd.width': 1080, 'hw.lcd.height': 2400, 'hw.lcd.density': 420, 'hw.keyboard': 'no', 'hw.mainKeys': 'no',
    'hw.gpu.enabled': 'yes', 'hw.gpu.mode': 'swiftshader', 'hw.camera.back': 'emulated', 'hw.gsmModem': 'yes', 'hw.gps': 'yes',
  };
  await fs.writeFile(path.join(dir, 'config.ini'), Object.entries(config).map(([k, v]) => `${k}=${v}`).join('\n') + '\n');
  await fs.writeFile(mine, 'node bench.mjs setup erases and rebuilds this phone.\n');
  await fs.writeFile(path.join(AVD_HOME, `${AVD}.ini`), `avd.ini.encoding=UTF-8\npath=${dir}\npath.rel=avd/${AVD}.avd\ntarget=${target}\n`);
  return true;
}

const CLOSE = /^(不用了|以后再说|不，谢谢|跳过|知道了|暂时不用|No thanks|Skip|Got it|Not now)$/;

/** From an empty phone to the snapshot, about four minutes. */
export async function buildSnapshot(port, log = console.log) {
  const e = new Emu(port);
  const launch = async (pkg, ms = 3000) => { await e.shell(`monkey -p ${pkg} -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1`); await sleep(ms); };
  log('starting an empty phone'); await e.start({ cold: true, wipe: true }); await e.waitForBoot({ timeout: 420000 });
  log('language and test settings'); await e.prepare();

  log('Chrome without its welcome pages');       // Chrome reads this file on images that allow adb root
  await e.shell("echo 'chrome --disable-fre --no-first-run --no-default-browser-check' > /data/local/tmp/chrome-command-line; chmod 644 /data/local/tmp/chrome-command-line; am force-stop com.android.chrome");
  const g = 'com.google.android';
  for (const p of [`${g}.contacts`, 'com.android.chrome', `${g}.deskclock`, `${g}.calendar`, `${g}.apps.messaging`, `${g}.gm`, `${g}.apps.photos`, `${g}.apps.maps`, `${g}.dialer`])
    await e.shell(`pm grant ${p} android.permission.POST_NOTIFICATIONS 2>/dev/null; true`);
  await launch('com.android.chrome', 5000); await tapText(e, CLOSE, { optional: true, tries: 2 });

  log('Messages without an account');
  await launch(`${g}.apps.messaging`, 4000); await tapText(e, /不登录账号|without an account/i, { optional: true, tries: 3 }); await sleep(2500);

  log('a calendar that lives on the phone');     // without an account there is none
  if (!/_id=/.test(await e.shell('content query --uri content://com.android.calendar/calendars --projection _id')))
    await e.shell("content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=phone&account_type=LOCAL' " +
      '--bind account_name:s:phone --bind account_type:s:LOCAL --bind name:s:phone --bind calendar_displayName:s:本机 --bind calendar_color:i:-14575885 ' +
      '--bind calendar_access_level:i:700 --bind ownerAccount:s:phone --bind visible:i:1 --bind sync_events:i:1 --bind calendar_timezone:s:Asia/Shanghai');

  log('first start of the other apps');
  for (const p of [`${g}.contacts`, `${g}.deskclock`, `${g}.documentsui`, `${g}.dialer`, 'com.android.settings']) {
    await launch(p, 2500); await tapText(e, CLOSE, { optional: true, tries: 1 });
  }
  await e.shell('am kill-all; input keyevent KEYCODE_HOME; logcat -c'); await sleep(4000);
  log(`saving the snapshot ${SNAPSHOT}`); await e.saveSnapshot();
  return e;
}
