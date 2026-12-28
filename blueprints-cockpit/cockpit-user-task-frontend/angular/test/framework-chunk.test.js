// Two builds without a change in the sources: the chunk with Angular has the same name in both. The
// file names are what the browser caches, so with the same name a browser takes Angular from its
// cache after a new build of the module. The chunks the Angular chunk imports must keep their names
// too, because a cached file imports by the names it was built with.
//
// This writes src/bc-build.js twice, builds each time into a folder of its own and puts the old
// src/bc-build.js back afterwards, so dist/micro-frontends and src/bc-build.js still match for the
// browser tests. Run `npm run build` before, it generates the API client the build needs.

import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, globSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, join, resolve } from 'node:path';
import { after, describe, it } from 'node:test';

const projectDir = resolve(import.meta.dirname, '..');
const bcBuildFile = join(projectDir, 'src', 'bc-build.js');
const bcBuildBefore = existsSync(bcBuildFile) ? readFileSync(bcBuildFile, 'utf8') : undefined;
const scratch = mkdtempSync(join(tmpdir(), 'framework-chunk-'));

after(() => {
  if (bcBuildBefore === undefined) rmSync(bcBuildFile, { force: true });
  else writeFileSync(bcBuildFile, bcBuildBefore);
  rmSync(scratch, { recursive: true, force: true });
});

/** Writes a new src/bc-build.js and builds into a folder of its own. Returns esbuild's metafile. */
function buildOnce(name) {
  const outdir = join(scratch, name);
  execFileSync(process.execPath, [join(projectDir, 'scripts', 'write-bc-build.mjs')], { stdio: 'ignore' });
  execFileSync(process.execPath, [join(projectDir, 'scripts', 'ng-build.mjs'), '--output-path', outdir], { stdio: 'ignore' });
  const [stats] = globSync(join(outdir, '**', 'browser-stats.json'));
  assert.ok(stats, `ng build wrote no browser-stats.json below ${outdir}`);
  return JSON.parse(readFileSync(stats, 'utf8'));
}

/** The name of the one output file with Angular in it, and the names of the files it imports. */
function frameworkChunk(metafile) {
  const withAngular = Object.entries(metafile.outputs).filter(([, { inputs }]) =>
    Object.keys(inputs).some((input) => input.includes('node_modules/@angular/core/')));
  assert.equal(withAngular.length, 1, `Angular is in one file, found ${withAngular.map(([output]) => output).join(', ')}`);
  const [[output, { entryPoint, imports }]] = withAngular;
  assert.equal(entryPoint, undefined, `Angular is in a chunk and not in an entry, found ${output}`);
  return { name: basename(output), imports: imports.map(({ path }) => basename(path)) };
}

describe('the chunk with Angular', () => {
  it('keeps its name, and so do the chunks it imports, when the module is built again', async () => {
    const first = buildOnce('first');
    // BUILD_ID counts milliseconds, so the second build has to start at least one later.
    await new Promise((done) => setTimeout(done, 5));
    const second = buildOnce('second');

    const names = (metafile) => Object.keys(metafile.outputs).map((output) => basename(output));
    assert.notDeepEqual(names(first), names(second), 'the two builds have different build ids, so some names differ');
    const firstChunk = frameworkChunk(first);
    const secondChunk = frameworkChunk(second);
    assert.equal(secondChunk.name, firstChunk.name);
    assert.deepEqual(secondChunk.imports, firstChunk.imports);
  });
});
