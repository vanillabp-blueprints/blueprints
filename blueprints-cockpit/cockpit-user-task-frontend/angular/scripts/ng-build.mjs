// Runs `ng build` without the last step of the Angular CLI, which bundles the chunks once more to
// get fewer of them.
//
// Without that step, the chunk with Angular depends on its own content only, and so does the hash
// in its name. The browser takes Angular from its cache after a new build of the module. With it,
// the CLI puts small helpers which Angular needs into main-<hash>.js. That file names every entry,
// and the entries are new in every build. So the chunk with Angular, which imports the helpers from
// it, would get a new name with every build too, and the browser would load about 50 KB again.
// test/framework-chunk.test.js builds twice and checks that the name stays.
//
// The CLI has no option for it, only the environment variable below, and an npm script cannot set
// a variable the same way on every operating system.
//
// Usage: node scripts/ng-build.mjs [<further arguments for ng build>]

import { spawnSync } from 'node:child_process';
import { join, resolve } from 'node:path';

const projectDir = resolve(import.meta.dirname, '..');
const { status } = spawnSync(
  process.execPath,
  [join(projectDir, 'node_modules', '@angular', 'cli', 'bin', 'ng.js'), 'build', ...process.argv.slice(2)],
  { cwd: projectDir, stdio: 'inherit', env: { ...process.env, NG_BUILD_OPTIMIZE_CHUNKS: 'false' } },
);
process.exit(status ?? 1);
