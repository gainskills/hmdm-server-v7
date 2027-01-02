const { createRequire } = require('node:module');
const { mkdirSync, mkdtempSync, rmSync, writeFileSync } = require('node:fs');
const path = require('node:path');

const buildRequire = createRequire(require.resolve('@angular/build/package.json'));
const { createBuilder } = buildRequire('@angular-devkit/architect');
const { executeKarmaBuilder } = require('@angular/build');

// Native Federation shares Angular in production. Karma does not: the linked kit
// resolves its own physical copy. Redirect its public framework entrypoints to
// Push's copy, including testing and primitives, using the builder's supported
// file replacements. The kit, Material, NgxMask and Settings remain real.
module.exports = createBuilder(async function* (options, context) {
  const karmaOptions = await context.validateOptions(options, '@angular/build:karma');
  const pushRequire = createRequire(path.join(context.workspaceRoot, 'package.json'));
  const kitRequire = createRequire(pushRequire.resolve('hmdm-ui-kit/package.json'));
  const cache = path.join(context.workspaceRoot, '.angular');
  mkdirSync(cache, { recursive: true });
  const fixtures = mkdtempSync(path.join(cache, 'push-test-runtime-'));
  const cleanup = () => rmSync(fixtures, { recursive: true, force: true });
  process.once('exit', cleanup);
  context.addTeardown(() => { process.off('exit', cleanup); cleanup(); });
  const replacements = [];
  const dependencies = pushRequire('./package.json').dependencies;
  for (const name of Object.keys(dependencies).filter((n) => n.startsWith('@angular/') && n !== '@angular/cdk')) {
    const canonical = pushRequire(`${name}/package.json`);
    const linked = kitRequire(`${name}/package.json`);
    if (canonical.version !== linked.version) throw new Error(`Push/UI-kit version mismatch: ${name}`);
    for (const entry of Object.keys(canonical.exports)) {
      if (entry === './package.json' || entry.includes('*')) continue;
      const specifier = name + (entry === '.' ? '' : entry.slice(1));
      const target = pushRequire.resolve(specifier);
      const source = kitRequire.resolve(specifier);
      if (source === target || !target.endsWith('.mjs')) continue;
      const fixture = path.join(fixtures, `${replacements.length}.mjs`);
      writeFileSync(fixture, `export * from ${JSON.stringify(target)};\n`);
      replacements.push({ replace: path.relative(context.workspaceRoot, source),
        with: path.relative(context.workspaceRoot, fixture) });
      context.logger.info(`Push test runtime: ${specifier} -> ${path.relative(context.workspaceRoot, target)}`);
    }
  }
  yield* executeKarmaBuilder({ ...karmaOptions,
    fileReplacements: [...(karmaOptions.fileReplacements ?? []), ...replacements],
  }, context);
});
