// Downloads NewPipeExtractor and its runtime dependencies, then compiles the sidecar.
// Only the first run needs the network. Java 21+ is required to run the sidecar.
import { createWriteStream, existsSync, mkdirSync, statSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { pipeline } from 'node:stream/promises';
import { Readable } from 'node:stream';

const here = dirname(fileURLToPath(import.meta.url));
const lib = join(here, 'lib');
const classes = join(here, 'classes');

const JARS = [
  ['https://jitpack.io/com/github/TeamNewPipe/NewPipeExtractor/v0.27.1/NewPipeExtractor-v0.27.1.jar', 'NewPipeExtractor.jar'],
  ['https://jitpack.io/com/github/TeamNewPipe/nanojson/e9d656ddb49a412a5a0a5d5ef20ca7ef09549996/nanojson-e9d656ddb49a412a5a0a5d5ef20ca7ef09549996.jar', 'nanojson.jar'],
  ['https://repo1.maven.org/maven2/org/jsoup/jsoup/1.24.1/jsoup-1.24.1.jar', 'jsoup.jar'],
  ['https://repo1.maven.org/maven2/com/google/code/findbugs/jsr305/3.0.2/jsr305-3.0.2.jar', 'jsr305.jar'],
  ['https://repo1.maven.org/maven2/com/google/protobuf/protobuf-javalite/4.36.2/protobuf-javalite-4.36.2.jar', 'protobuf-javalite.jar'],
  ['https://repo1.maven.org/maven2/org/mozilla/rhino/1.8.1/rhino-1.8.1.jar', 'rhino.jar'],
  ['https://repo1.maven.org/maven2/org/mozilla/rhino-engine/1.8.1/rhino-engine-1.8.1.jar', 'rhino-engine.jar'],
];

async function download(url, target) {
  const response = await fetch(url);
  if (!response.ok) throw new Error(`${response.status} ${url}`);
  await pipeline(Readable.fromWeb(response.body), createWriteStream(target));
  if (statSync(target).size < 1024) throw new Error(`Download too small: ${url}`);
}

export function sidecarCommand() {
  const separator = process.platform === 'win32' ? ';' : ':';
  return {
    command: process.env.JAVA || 'java',
    args: ['-cp', `${classes}${separator}${join(lib, '*')}`, 'Sidecar', String(process.env.SIDECAR_PORT || 8099)],
  };
}

export async function ensureSidecarFiles(log = () => {}) {
  mkdirSync(lib, { recursive: true });
  for (const [url, name] of JARS) {
    const target = join(lib, name);
    if (existsSync(target) && statSync(target).size > 1024) continue;
    log(`Lade ${name} …`);
    await download(url, target);
  }
  mkdirSync(classes, { recursive: true });
  const source = join(here, 'Sidecar.java');
  const target = join(classes, 'Sidecar.class');
  if (existsSync(target) && statSync(target).mtimeMs >= statSync(source).mtimeMs) return;
  log('Kompiliere NewPipe-Sidecar …');
  const result = spawnSync(process.env.JAVAC || 'javac', ['-cp', join(lib, '*'), '-d', classes, source], {
    stdio: 'inherit',
  });
  if (result.status !== 0) throw new Error('javac failed');
}
