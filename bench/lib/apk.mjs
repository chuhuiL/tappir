// Builds the small test apps in apps/ with the Android SDK tools alone, in a few seconds and without Gradle.
import { promises as fs, existsSync, readdirSync, statSync } from 'node:fs';
import path from 'node:path';
import { BENCH, EXE, OUT, SDK } from './config.mjs';
import { sh } from './emu.mjs';

const { JAVA_HOME } = process.env;
export const jdk = (tool) => (JAVA_HOME ? path.join(JAVA_HOME, 'bin', tool + EXE) : tool);

function newest(dir, pick) {
  const at = path.join(SDK, dir);
  if (!existsSync(at)) throw new Error(`${at} is missing; install it with the SDK manager`);
  const key = (n) => (n.match(/\d+/g) ?? []).map(Number);
  const all = readdirSync(at).filter((n) => pick.test(n)).sort((a, b) => { const x = key(a), y = key(b); return (x[0] - y[0]) || ((x[1] ?? 0) - (y[1] ?? 0)); });
  if (!all.length) throw new Error(`nothing usable in ${at}`);
  return path.join(at, all.at(-1));
}

function files(dir, ext) {
  return readdirSync(dir, { recursive: true }).map((f) => path.join(dir, f)).filter((f) => (ext ? f.endsWith(ext) : statSync(f).isFile()));
}

/** "ledger-2" is apps/ledger with version code 2. Returns the path of a signed APK; builds only when a source is newer. */
export async function apk(name) {
  const [, app, version = '1'] = name.match(/^([a-z]+)(?:-(\d+))?$/) ?? [];
  const src = path.join(BENCH, 'apps', app ?? '');
  if (!app || !existsSync(path.join(src, 'AndroidManifest.xml'))) throw new Error(`no test app "${name}"`);
  const out = path.join(OUT, 'apk'), done = path.join(out, `${app}-${version}.apk`), work = path.join(out, `${app}-${version}-${process.pid}`);   // two runs may build at once
  if (existsSync(done) && files(src).every((f) => statSync(f).mtimeMs < statSync(done).mtimeMs)) return done;

  const tools = newest('build-tools', /^\d[\d.]*$/), jar = path.join(newest('platforms', /^android-[\d.]+$/), 'android.jar');
  await fs.rm(work, { recursive: true, force: true });
  await fs.mkdir(path.join(work, 'classes'), { recursive: true });
  const at = (f) => path.join(work, f);
  await sh(path.join(tools, 'aapt2' + EXE), ['compile', '--dir', path.join(src, 'res'), '-o', at('res.zip')]);
  await sh(path.join(tools, 'aapt2' + EXE), ['link', '-o', at('u.apk'), '-I', jar, '--manifest', path.join(src, 'AndroidManifest.xml'),
    '--version-code', version, '--version-name', version, '--java', at('gen'), at('res.zip')]);
  await sh(jdk('javac'), ['-nowarn', '-encoding', 'UTF-8', '--release', '17', '-cp', jar, '-d', at('classes'), ...files(path.join(src, 'src'), '.java'), ...files(at('gen'), '.java')]);
  await sh(jdk('jar'), ['cf', at('classes.jar'), '-C', at('classes'), '.']);
  await sh(jdk('java'), ['-cp', path.join(tools, 'lib', 'd8.jar'), 'com.android.tools.r8.D8', '--min-api', '30', '--lib', jar, '--output', work, at('classes.jar')]);
  await sh(jdk('jar'), ['uf', at('u.apk'), '-C', work, 'classes.dex']);
  await sh(path.join(tools, 'zipalign' + EXE), ['-f', '4', at('u.apk'), at('a.apk')]);
  // A throwaway key, made on this machine for these test apps only.
  const key = path.join(out, 'test.jks');
  if (!existsSync(key)) {
    await sh(jdk('keytool'), ['-genkeypair', '-keystore', at('test.jks'), '-storepass', 'android', '-keypass', 'android', '-alias', 't', '-keyalg', 'RSA', '-validity', '9999', '-dname', 'CN=bench']);
    await fs.link(at('test.jks'), key).catch(() => existsSync(key) || fs.copyFile(at('test.jks'), key));    // the first one wins: an update needs the same key
  }
  await sh(jdk('java'), ['-jar', path.join(tools, 'lib', 'apksigner.jar'), 'sign', '--ks', key, '--ks-pass', 'pass:android', '--out', at('done.apk'), at('a.apk')]);
  await fs.rename(at('done.apk'), done).catch((e) => { if (!existsSync(done)) throw e; });
  await fs.rm(work, { recursive: true, force: true });
  return done;
}
