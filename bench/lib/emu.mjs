// Android Emulator control for Windows, macOS and Linux. Node 20+, no packages.
//
// Safe on a shared machine: every adb call names its own serial, the adb server is never killed,
// and stop() only ends an emulator that start() launched.
import { spawn, execFile } from 'node:child_process';
import { promises as fs, closeSync, mkdirSync, openSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';
import path from 'node:path';
import os from 'node:os';
import net from 'node:net';
import { ADB, AVD, AVD_HOME, EMULATOR, OUT, PORT, SDK, SNAPSHOT } from './config.mjs';

const RUN = path.join(OUT, 'run');

export function sh(file, args, { timeout = 60000, encoding = 'utf8', okCodes = [0], input, env } = {}) {
  return new Promise((resolve, reject) => {
    const child = execFile(file, args, { timeout, encoding, env, maxBuffer: 256 << 20, windowsHide: true },
      (err, stdout, stderr) => {
        const code = err ? (typeof err.code === 'number' ? err.code : -1) : 0;
        if (err && !okCodes.includes(code)) {
          reject(new Error(`${path.basename(file)} ${args.join(' ')} -> ${err.killed ? 'timeout' : code}: ` +
            `${String(stderr || stdout).trim().slice(0, 600)}`));
        } else resolve({ stdout, stderr: String(stderr), code });
      });
    if (input !== undefined) { child.stdin.end(input); }
  });
}

/** One emulator, addressed by console port (even number, 5554-5682). */
export class Emu {
  constructor(port = PORT) {
    this.port = Number(port);
    this.serial = `emulator-${this.port}`;
    this.pidFile = path.join(RUN, `${this.serial}.json`);
    this.logFile = path.join(RUN, `${this.serial}.log`);
  }
  /** Another program may restart the adb server at any moment. The command was not carried out then, so it is simply sent again. */
  async adb(args, opts) {
    for (let i = 0; ; i++) {
      try { return await sh(ADB, ['-s', this.serial, ...args], opts); } catch (e) {
        if (i === 3 || !/daemon (still )?not running|cannot connect to daemon|failed to (check|start) (server|daemon)/i.test(e.message)) throw e;
        await sleep(2000);
      }
    }
  }
  /** Run a command line in the device shell; returns trimmed stdout. */
  async shell(cmd, opts) { return (await this.adb(['shell', cmd], opts)).stdout.trim(); }
  /** Emulator console command (adb supplies the console auth token itself). */
  async console(...args) {
    const { stdout } = await this.adb(['emu', ...args], { timeout: 120000 });
    if (/^KO/m.test(stdout)) throw new Error(`console ${args.join(' ')}: ${stdout.trim()}`);
    return stdout.trim();
  }
  async state() {
    const { stdout, code } = await this.adb(['get-state'], { okCodes: [0, 1] });
    return code === 0 ? stdout.trim() : 'absent';
  }
  /** Two test runs on one phone spoil each other without a word, so the second one is refused. */
  claim() {
    const file = path.join(RUN, `${this.serial}.busy`);
    mkdirSync(RUN, { recursive: true });
    try { writeFileSync(file, String(process.pid), { flag: 'wx' }); } catch {      // there is one already; only the first of two gets this far
      const other = Number(readFileSync(file, 'utf8'));
      if (other && other !== process.pid && alive(other)) throw new Error(`another test run (process ${other}) is using ${this.serial}; if that is over, delete ${file}`);
      writeFileSync(file, String(process.pid));
    }
    process.once('exit', () => rmSync(file, { force: true }));
  }
  record() { try { return JSON.parse(readFileSync(this.pidFile, 'utf8')); } catch { return null; } }

  async start({ gpu = 'swiftshader', snapshot = SNAPSHOT, cold = false, readOnly = false, window = false,
                wipe = false, locale, avd = AVD, env = {}, extra = [], memory, cores } = {}) {
    if (await this.state() !== 'absent') throw new Error(`${this.serial} is already running`);
    if (await portBusy(this.port)) throw new Error(`port ${this.port} is in use; pass another even --port`);
    if (!cold) await this.checkSnapshot(avd, snapshot, gpu);
    await fs.mkdir(RUN, { recursive: true });
    const args = ['-avd', avd, '-port', String(this.port), '-gpu', gpu, '-accel', 'on',
      '-no-audio', '-no-boot-anim', '-no-metrics', '-crash-report-mode', 'never', '-timezone', 'Asia/Shanghai'];
    if (!window) args.push('-no-window');
    if (readOnly) args.push('-read-only');
    if (wipe) args.push('-wipe-data');
    if (locale) args.push('-change-locale', locale);
    if (memory) args.push('-memory', String(memory));
    if (cores) args.push('-cores', String(cores));
    // Never auto-save on exit: the named snapshot stays the only truth.
    if (cold) args.push('-no-snapshot'); else args.push('-snapshot', snapshot, '-no-snapshot-save');
    args.push(...extra);
    const fd = openSync(this.logFile, 'w');
    const child = spawn(EMULATOR, args, { detached: true, windowsHide: true, stdio: ['ignore', fd, fd],
      env: { ...process.env, ANDROID_HOME: SDK, ANDROID_SDK_ROOT: SDK, ...env } });
    closeSync(fd);
    await new Promise((res, rej) => { child.once('spawn', res); child.once('error', rej); });
    const rec = { pid: child.pid, port: this.port, avd, snapshot: cold ? null : snapshot,
      options: { gpu, readOnly, window, avd, env, extra, memory, cores }, args, startedAt: Date.now() };
    await fs.writeFile(this.pidFile, JSON.stringify(rec, null, 2));
    child.unref();
    return rec;
  }

  /**
   * A snapshot only loads under the -gpu mode it was saved with. On a mismatch the emulator either cold-boots without a word
   * or (with -force-snapshot-load) DELETES the snapshot, so look before starting.
   */
  async checkSnapshot(avd, name, gpu) {
    const dir = path.join(AVD_HOME, `${avd}.avd`, 'snapshots', name);
    const ini = await fs.readFile(path.join(dir, 'hardware.ini'), 'utf8').catch(() => null);
    if (ini === null) throw new Error(`phone "${avd}" has no snapshot "${name}"; build it with: node bench.mjs setup`);
    const saved = (ini.match(/^hw\.gpu\.mode\s*=\s*(\S+)/m) || [])[1];
    if (saved && saved !== gpu) throw new Error(`snapshot "${name}" was saved with --gpu ${saved}; it cannot load with --gpu ${gpu}`);
  }

  /** Resolves when Android is really usable: boot flag set, package manager up, launcher drawn. */
  async waitForBoot({ timeout = 240000 } = {}) {
    const t0 = Date.now(), marks = {}, rec = this.record();
    const mark = (k) => { marks[k] ??= Date.now() - (rec?.startedAt ?? t0); };
    while (Date.now() - t0 < timeout) {
      if (rec && !alive(rec.pid)) throw new Error(`emulator process ended; see ${this.logFile}`);
      try {
        if (await this.state() === 'device') {
          mark('adb');
          const out = await this.shell(
            'getprop sys.boot_completed; pm path android 2>/dev/null | head -1; ' +
            "dumpsys window 2>/dev/null | grep -m1 mCurrentFocus", { timeout: 15000 });
          const [boot, pm, ...focus] = out.split(/\r?\n/);
          if (boot.trim() === '1') {
            mark('boot_completed');
            if ((pm || '').startsWith('package:') && /u0 \S+\/\S+/.test(focus.join(' '))) {
              mark('ready');
              const up = Number((await this.shell('cat /proc/uptime')).split(' ')[0]) * 1000;
              if (rec?.snapshot && !rec.checked) {
                if (up < Date.now() - rec.startedAt) throw Object.assign(new Error(`snapshot "${rec.snapshot}" did not load; the phone cold-booted instead`), { fatal: true });
                await fs.writeFile(this.pidFile, JSON.stringify({ ...rec, checked: true }, null, 2));
              }
              return marks;
            }
          }
        }
      } catch (err) { if (err.fatal) throw err; /* otherwise adb is still coming up */ }
      await sleep(200);
    }
    throw new Error(`${this.serial} did not boot in ${timeout} ms; see ${this.logFile}`);
  }

  /** Settings that make runs repeatable. Needs a Google APIs (not Google Play) image for `adb root`. */
  async prepare({ locale = 'zh-CN' } = {}) {
    await this.root();
    if (await this.shell('getprop persist.sys.locale') !== locale) {
      await this.shell(`setprop persist.sys.locale ${locale}; setprop ctl.restart zygote`);
      await sleep(3000);
      await this.waitForBoot();
      await this.root();
    }
    await this.shell([
      'settings put global window_animation_scale 0', 'settings put global transition_animation_scale 0',
      'settings put global animator_duration_scale 0', 'settings put global stay_on_while_plugged_in 7',
      'settings put system screen_off_timeout 1800000', 'settings put system time_12_24 24',
      'settings put secure show_ime_with_hard_keyboard 1', 'settings put global device_provisioned 1',
      'settings put secure user_setup_complete 1', 'settings put global heads_up_notifications_enabled 0',
      'locksettings set-disabled true', 'input keyevent KEYCODE_WAKEUP', 'wm dismiss-keyguard',
      'cmd statusbar collapse', 'input keyevent KEYCODE_HOME'].join('; '));
  }
  async root() {
    if (await this.shell('id -u') === '0') return;
    await this.adb(['root'], { okCodes: [0, 1] });
    for (let i = 0; i < 100; i++) {
      try { if (await this.shell('id -u', { timeout: 3000 }) === '0') return; } catch { /* adbd restarts */ }
      await sleep(100);
    }
    throw new Error('adb root failed (is this a Google Play image?)');
  }

  async saveSnapshot(name = SNAPSHOT) { return this.console('avd', 'snapshot', 'save', name); }
  /**
   * Rolls the whole phone (RAM and disk) back by starting it again from the snapshot, 10 to 20 s.
   * BENCH_FAST_RESET=1 loads the snapshot into the running phone instead, which takes half the time. It is not the default:
   * in our runs on Windows, 4 of about 20 such loads crashed the phone's system or the emulator.
   */
  async reset(name = SNAPSHOT) {
    const t0 = performance.now(), rec = this.record(), took = () => Math.round(performance.now() - t0);
    if (!rec) throw new Error(`${this.serial} was not started by the bench, so it will not be reset; start one with: node bench.mjs start`);
    if (process.env.BENCH_FAST_RESET === '1' && !rec.options.readOnly && alive(rec.pid)) {       // read-only copies refuse it
      const loaded = await this.console('avd', 'snapshot', 'load', name).then(() => true, () => false);
      for (let i = 0; loaded && i < 200 && alive(rec.pid); i++) {
        const up = await this.shell('getprop sys.boot_completed; pm path android', { timeout: 5000 }).catch(() => '');
        if (/^1\s+package:/.test(up)) return { restarted: false, usableMs: took() };
        await sleep(100);
      }
    }
    await this.stop();
    await this.start({ ...rec.options, snapshot: name });
    await this.waitForBoot();
    return { restarted: true, usableMs: took() };
  }
  async listSnapshots() { return this.console('avd', 'snapshot', 'list'); }

  async install(apk, { grant = true } = {}) {
    const args = ['install', '-r', '-t', '-d']; if (grant) args.push('-g');
    const { stdout, stderr } = await this.adb([...args, path.resolve(apk)], { timeout: 180000 });
    if (!/Success/.test(stdout + stderr)) throw new Error(stdout + stderr);
    return 'Success';
  }

  /** component: com.example.app/.MyService or com.example.app/com.example.app.MyService. Other enabled services are kept. */
  async enableService(component, on = true) {
    const [pkg, cls] = component.split('/');
    if (!cls) throw new Error('expected package/ServiceClass');
    const full = `${pkg}/${cls.startsWith('.') ? pkg + cls : cls}`;
    if (on) await this.shell(`appops set ${pkg} ACCESS_RESTRICTED_SETTINGS allow`, { okCodes: [0, 1, 255] });
    const cur = await this.shell('settings get secure enabled_accessibility_services');
    const list = cur === 'null' || !cur ? [] : cur.split(':').filter(s => s && s !== full && s !== `${pkg}/${cls}`);
    if (on) list.push(full);
    // Right after an installation Android sometimes misses the change, so it is made again when nothing happens.
    for (let i = 0; i < 4; i++) {
      await this.shell('settings delete secure enabled_accessibility_services');
      if (list.length) await this.shell(`settings put secure enabled_accessibility_services '${list.join(':')}'`);
      await this.shell(`settings put secure accessibility_enabled ${list.length ? 1 : 0}`);
      for (const end = Date.now() + 7000; Date.now() < end;) {
        const { crashed } = await this.services();
        if (crashed.includes(full)) throw new Error(`${full} crashed on start; see logcat`);
        if (await this.isServiceRunning(full) === on) return `${full} ${on ? 'running' : 'stopped'}`;
        await sleep(100);
      }
    }
    throw new Error(`${full} did not ${on ? 'start' : 'stop'} (manifest, BIND_ACCESSIBILITY_SERVICE or class name?)`);
  }
  /** `dumpsys accessibility` prints bound services by label only, so the process check comes from the activity manager. */
  async isServiceRunning(component) {
    const [pkg, cls] = component.split('/'), full = `${pkg}/${cls.startsWith('.') ? pkg + cls : cls}`;
    const { enabled, binding } = await this.services();
    const d = await this.shell(`dumpsys activity services ${full}`);
    const up = /app=ProcessRecord/.test(d) && /ConnectionRecord/.test(d);
    return up && enabled.includes(full) && !binding.includes(full);
  }
  async services() {
    const d = await this.shell('dumpsys accessibility');
    const grab = (label) => [...((d.match(new RegExp(`${label}\\s*:\\s*\\{(.*)`)) || [])[1] || '').matchAll(/([\w.]+)\/([\w.$]+)/g)]
      .map(m => `${m[1]}/${m[2].startsWith('.') ? m[1] + m[2] : m[2]}`);
    return { enabled: grab('Enabled services'), binding: grab('Binding services'), crashed: grab('Crashed services'),
      boundLabels: [...((d.match(/Bound services\s*:\s*\{(.*)/) || [])[1] || '').matchAll(/Service\[label=([^,]*)/g)].map(m => m[1]) };
  }

  /** PNG bytes of the screen. */
  async screenshot(out) {
    const { stdout } = await this.adb(['exec-out', 'screencap', '-p'], { encoding: 'buffer' });
    if (stdout.length < 100 || stdout.readUInt32BE(0) !== 0x89504e47) throw new Error('screencap returned no PNG');
    if (out) { await fs.mkdir(path.dirname(path.resolve(out)), { recursive: true }); await fs.writeFile(out, stdout); }
    return stdout;
  }
  /** Element tree as XML. WARNING: this destroys and re-creates every running accessibility service (about 1 s), so never call it during an agent run. */
  async uiDump(out) {
    const xml = (await this.adb(['exec-out', 'uiautomator dump --compressed /data/local/tmp/ui.xml >/dev/null && cat /data/local/tmp/ui.xml'], { timeout: 30000 })).stdout;
    if (!xml.includes('<hierarchy')) throw new Error('uiautomator dump failed: ' + xml.slice(0, 200));
    if (out) await fs.writeFile(out, xml);
    return xml;
  }

  /**
   * PIDs that belong to this emulator: the launcher `start` recorded plus the qemu child, which registers itself by console port.
   * Numbers of ended processes are given out again, so only those count that were born when the phone was started.
   */
  async pids() {
    const out = new Set(), rec = this.record();
    if (rec) out.add(rec.pid);
    for (const dir of runningDirs()) {
      for (const f of await fs.readdir(dir).catch(() => [])) {
        const m = f.match(/^pid_(\d+)\.ini$/); if (!m) continue;
        const line = (await fs.readFile(path.join(dir, f), 'utf8').catch(() => '')).split(/\r?\n/).find(l => l.startsWith('port.serial='));
        if (line === `port.serial=${this.port}`) out.add(Number(m[1]));
      }
    }
    const live = [...out].filter(alive), born = rec && live.length ? await births(live) : new Map();
    return live.filter((pid) => born.get(pid) > rec.startedAt - 60000 && born.get(pid) < rec.startedAt + 180000);
  }
  async stop({ timeout = 40000, patience = 10000 } = {}) {
    const foreign = `${this.serial} was not started by this script; leaving it alone`;
    if (!this.record()) throw new Error(foreign);
    let left = await this.pids();
    const t0 = Date.now();
    if (left.length) {
      if (await this.state() !== 'absent') { try { await this.console('kill'); } catch { /* the socket closes while it exits */ } }
    } else while (await this.state() !== 'absent') {        // adb shows a phone that crashed for a few seconds more
      if (Date.now() - t0 > patience) throw new Error(foreign);
      await sleep(200);
    }
    const drain = async (ms) => { const t = Date.now(); while ((left = left.filter(alive)).length && Date.now() - t < ms) await sleep(200); };
    await drain(timeout);
    const forced = left.length > 0;
    for (const pid of left) {
      if (process.platform === 'win32') await sh('taskkill', ['/PID', String(pid), '/T', '/F'], { okCodes: [0, 1, 128, 255] });
      else process.kill(pid, 'SIGKILL');
    }
    await drain(5000);
    await fs.rm(this.pidFile, { force: true });
    return { forced, ms: Date.now() - t0, stillRunning: left };
  }
}

export function alive(pid) { try { process.kill(pid, 0); return true; } catch (e) { return e.code === 'EPERM'; } }
/** When these processes were started, in milliseconds. One that may not be looked at is left out. */
async function births(pids) {
  const out = process.platform === 'win32'
    ? await sh('powershell', ['-NoProfile', '-NonInteractive', '-Command', `Get-Process -Id ${pids.join(',')} -ErrorAction SilentlyContinue | ` +
      'ForEach-Object { if ($_.StartTime) { "$($_.Id) $(([DateTimeOffset]$_.StartTime).ToUnixTimeMilliseconds())" } }'], { okCodes: [0, 1] })
    : await sh('ps', ['-o', 'pid=', '-o', 'lstart=', '-p', pids.join(',')], { okCodes: [0, 1], env: { ...process.env, LC_ALL: 'C' } });
  return new Map(out.stdout.split('\n').map((l) => l.trim().match(/^(\d+) +(.+)$/)).filter(Boolean)
    .map(([, pid, at]) => [Number(pid), /^\d+$/.test(at) ? Number(at) : Date.parse(at)]));
}
/** Where the emulator registers its running processes. */
function runningDirs() {
  if (process.platform === 'win32') return [path.join(os.tmpdir(), 'avd', 'running')];
  if (process.platform === 'darwin') return [path.join(os.homedir(), 'Library', 'Caches', 'TemporaryItems', 'avd', 'running')];
  return [process.env.XDG_RUNTIME_DIR, `/run/user/${process.getuid?.()}`, path.join(os.homedir(), '.android')]
    .filter(Boolean).map((d) => path.join(d, 'avd', 'running'));
}
function portBusy(port) {
  return new Promise((res) => {
    const s = net.connect({ host: '127.0.0.1', port }, () => { s.destroy(); res(true); });
    s.on('error', () => res(false));
  });
}
