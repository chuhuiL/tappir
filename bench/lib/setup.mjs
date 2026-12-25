// Makes the test phone: an emulator of its own and the snapshot every run starts from.
// The phone speaks Chinese, has no lock screen, no animations and no welcome pages left.
import { promises as fs, existsSync } from 'node:fs';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { ADB, AVD, AVD_HOME, EMULATOR, IMAGE, SDK, SNAPSHOT } from './config.mjs';
import { Emu, sh } from './emu.mjs';
import { jdk } from './apk.mjs';
import { changes } from './judge.mjs';
import { snapshot } from './state.mjs';
import { nodes } from './ui.mjs';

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
    'hw.device.manufacturer': 'Google', 'hw.device.name': 'pixel_7',   // decides the height of the status bar, and some scripts tap by place
    'hw.lcd.width': 1080, 'hw.lcd.height': 2400, 'hw.lcd.density': 420, 'hw.keyboard': 'no', 'hw.mainKeys': 'no',
    'hw.gpu.enabled': 'yes', 'hw.gpu.mode': 'swiftshader', 'hw.camera.back': 'emulated', 'hw.gsmModem': 'yes', 'hw.gps': 'yes',
  };
  await fs.writeFile(path.join(dir, 'config.ini'), Object.entries(config).map(([k, v]) => `${k}=${v}`).join('\n') + '\n');
  await fs.writeFile(mine, 'node bench.mjs setup erases and rebuilds this phone.\n');
  await fs.writeFile(path.join(AVD_HOME, `${AVD}.ini`), `avd.ini.encoding=UTF-8\npath=${dir}\npath.rel=avd/${AVD}.avd\ntarget=${target}\n`);
  return true;
}

const CLOSE = /^(不用了|以后再说|不，谢谢|跳过|知道了|暂时不用|等待|Wait|No thanks|Skip|Got it|Not now)$|不登录账号|without an account/i;
const G = 'com.google.android';
/** App and something that only its real start page shows. A welcome page left in the snapshot would spoil every task. */
const APPS = [
  ['com.android.chrome', /搜索或输入网址|Search or type/i], [`${G}.apps.messaging`, /开始聊天|发起聊天|Start chat/i], [`${G}.contacts`, /创建联系人|Create contact/i],
  [`${G}.deskclock`, /闹钟|Alarm/i], [`${G}.documentsui`, /下载|Download/i], [`${G}.dialer`, /拨号键盘|key ?pad/i], ['com.android.settings', /搜索设置|Search/i],
];

/** Opens an app and closes welcome pages until its start page is there and stays there. */
async function firstStart(e, app, ready) {
  let seen = [], good = 0, lost = 0;
  for (const end = Date.now() + 240000; Date.now() < end;) {
    await e.shell(`monkey -p ${app} -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1`);
    await sleep(3000);
    const all = nodes(await e.uiDump().catch(() => ''));
    seen = all.map((n) => n.label).filter(Boolean);
    const close = all.find((n) => CLOSE.test(n.label));
    if (close) { await e.shell(`input tap ${close.x} ${close.y}`); await sleep(2500); }
    good = !close && seen.some((t) => ready.test(t)) ? good + 1 : 0;
    if (good === 2) return;
    lost = close || good ? 0 : lost + 1;
    if (lost > 3) { await e.shell('input keyevent KEYCODE_BACK'); lost = 0; }        // some other page of the app
  }
  throw new Error(`${app} does not get past: ${seen.slice(0, 8).join(' | ') || 'an empty screen'}`);
}

/** A new phone writes many settings in its first minutes, some of them when Google's servers answer. All of that belongs before the snapshot. */
async function quiet(e) {
  const start = Date.now();
  let last = await snapshot(e);
  for (let still = 0; still < 3 && Date.now() - start < 480000;) {
    await sleep(15000);
    const next = await snapshot(e), served = next.serverSettings.length > 0 || Date.now() - start > 240000;   // without internet they never come
    still = !changes(last, next).length && served ? still + 1 : 0;
    last = next;
  }
}

/** From an empty phone to the snapshot, five to fifteen minutes. */
export async function buildSnapshot(port, log = console.log) {
  const e = new Emu(port);
  if (await e.state() !== 'absent') await e.stop();
  log('starting an empty phone'); await e.start({ cold: true, wipe: true }); await e.waitForBoot({ timeout: 420000 });
  log('language and test settings'); await e.prepare();
  // Chrome reads this file on images that allow adb root.
  await e.shell("echo 'chrome --disable-fre --no-first-run --no-default-browser-check' > /data/local/tmp/chrome-command-line; chmod 644 /data/local/tmp/chrome-command-line; am force-stop com.android.chrome");
  for (const p of [...APPS.map(([app]) => app), `${G}.calendar`, `${G}.gm`, `${G}.apps.photos`, `${G}.apps.maps`])
    await e.shell(`pm grant ${p} android.permission.POST_NOTIFICATIONS 2>/dev/null; true`);

  log('a calendar that lives on the phone');     // without an account there is none
  if (!/_id=/.test(await e.shell('content query --uri content://com.android.calendar/calendars --projection _id')))
    await e.shell("content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=phone&account_type=LOCAL' " +
      '--bind account_name:s:phone --bind account_type:s:LOCAL --bind name:s:phone --bind calendar_displayName:s:本机 --bind calendar_color:i:-14575885 ' +
      '--bind calendar_access_level:i:700 --bind ownerAccount:s:phone --bind visible:i:1 --bind sync_events:i:1 --bind calendar_timezone:s:Asia/Shanghai');

  log('first start of every app');
  for (const [app, ready] of APPS) await firstStart(e, app, ready);
  log('waiting until the phone changes nothing by itself');
  await quiet(e);
  log('second start of every app');              // Messages asks for an account only now
  for (const [app, ready] of APPS) { await e.shell(`am force-stop ${app}`); await firstStart(e, app, ready); }
  await e.shell('am kill-all; input keyevent KEYCODE_HOME; logcat -c'); await sleep(4000);
  log(`saving the snapshot ${SNAPSHOT}`); await e.saveSnapshot();
  return e;
}
