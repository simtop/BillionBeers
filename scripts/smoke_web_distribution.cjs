#!/usr/bin/env node

const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { DevTools, FetchInterceptor } = require('./web_smoke_devtools.cjs');

const distribution = path.resolve(process.argv[2] || 'web-app/build/dist/wasmJs/productionExecutable');
const prefix = '/web-smoke/';
const browserCandidates = [
  '/Applications/Brave Browser.app/Contents/MacOS/Brave Browser',
  'google-chrome',
  'google-chrome-stable',
  'chromium',
  'chromium-browser',
];
const browser = process.env.WEB_SMOKE_BROWSER || process.env.CHROME_BIN || browserCandidates.find(candidate => {
  if (candidate.includes('/')) return fs.existsSync(candidate);
  try {
    require('node:child_process').execFileSync('sh', ['-lc', `command -v ${candidate}`]);
    return true;
  } catch (_) {
    return false;
  }
});

if (!browser) {
  console.error('Web smoke browser not found; set WEB_SMOKE_BROWSER or CHROME_BIN');
  process.exit(2);
}

const smokeEvidenceDir = process.env.WEB_SMOKE_ARTIFACT_DIR ? path.resolve(process.env.WEB_SMOKE_ARTIFACT_DIR) : null;
const ANSI_PATTERN = /\x1b(?:\[[0-?]*[ -/]*[@-~]|\][^\x07]*(?:\x07|\x1b\\))/g;
const RUNNER_PATH_PATTERN = /(?:\/Users|\/home|\/opt|\/private|\/tmp)\/[^\s,)]+/g;
const WASM_MEMORY_DEPRECATION = 'Accessing `memory` via `wasmExports` is deprecated. Use `kotlin.wasm.unsafe.wasmMemory` or update dependencies. Read more: https://kotl.in/vr3szr';

function sanitizeDiagnostic(value) {
  return String(value)
    .replace(ANSI_PATTERN, '')
    .replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/g, ' ')
    .replace(RUNNER_PATH_PATTERN, '<runner-path>')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 1000);
}

function originOnly(url) {
  try {
    return new URL(url).origin;
  } catch (_) {
    return '<invalid-url>';
  }
}

async function writeFailureEvidence({ devtools, browserVersion, errors, requests, smokeError }) {
  if (!smokeEvidenceDir) return;
  try {
    await fs.promises.mkdir(smokeEvidenceDir, { recursive: true });
    let page = null;
    if (devtools) {
      try {
        const result = await devtools.send('Runtime.evaluate', {
          expression: `({
            path: location.pathname,
            hash: location.hash,
            viewport: [innerWidth, innerHeight],
          })`,
          returnByValue: true,
        });
        page = result.result?.value || null;
      } catch (error) {
        errors.push(`page state: ${sanitizeDiagnostic(error.message)}`);
      }
    }
    const diagnostic = {
      schema: 1,
      browser: sanitizeDiagnostic(browserVersion?.product || browser),
      error: sanitizeDiagnostic(smokeError?.message || 'Web smoke failed'),
      errors: errors.slice(0, 20).map(sanitizeDiagnostic),
      page,
      request_origins: [...new Set(requests.map(originOnly))].sort().slice(0, 20),
    };
    await fs.promises.writeFile(
      path.join(smokeEvidenceDir, 'web-smoke-failure.json'),
      `${JSON.stringify(diagnostic, null, 2)}\n`,
      'utf8',
    );
    if (devtools) {
      try {
        const screenshot = await devtools.send('Page.captureScreenshot', { format: 'png' });
        await fs.promises.writeFile(path.join(smokeEvidenceDir, 'web-smoke-failure.png'), Buffer.from(screenshot.data, 'base64'));
      } catch (error) {
        console.error(`Web smoke screenshot capture failed: ${sanitizeDiagnostic(error.message)}`);
      }
    }
  } catch (error) {
    console.error(`Web smoke evidence write failed: ${sanitizeDiagnostic(error.message)}`);
  }
}

const beer = {
  id: 'web-smoke-1',
  name: 'Web Smoke Lager',
  abv: 4.8,
  ibu: 20,
  image: { url: '' },
  available: true,
  translations: [{ language: { code: 'en' }, slogan: 'Smoke fixture', description: 'Production smoke fixture.' }],
  food_pairing: ['chips'],
  minimum_serving_temperature: 4,
  maximum_serving_temperature: 8,
};

function fixtureResponse(url) {
  const request = new URL(url);
  let body = [];
  if (request.pathname === '/beers') body = [beer];
  if (request.pathname === '/typologies') body = [{ id: 'web-smoke-style', name: 'Lager' }];
  if (request.pathname === '/breweries') body = [{ id: 'web-smoke-brewery', name: 'Smoke Brewery' }];
  return {
    status: 200,
    headers: {
      'content-type': 'application/json',
      'access-control-allow-origin': '*',
      'access-control-expose-headers': 'X-Total-Count',
      'x-total-count': '1',
    },
    body: JSON.stringify(body),
  };
}

function startServer(compressed) {
  const server = http.createServer((request, response) => {
    const requestPath = decodeURIComponent(new URL(request.url, 'http://127.0.0.1').pathname);
    if (!requestPath.startsWith(prefix)) {
      response.writeHead(404).end();
      return;
    }
    const relative = requestPath.slice(prefix.length);
    const file = path.resolve(distribution, relative || 'index.html');
    if (!file.startsWith(`${distribution}${path.sep}`) && file !== distribution) {
      response.writeHead(403).end();
      return;
    }
    const contentType = file.endsWith('.js') ? 'application/javascript' :
      file.endsWith('.png') ? 'image/png' :
      file.endsWith('.wasm') ? 'application/wasm' : 'text/html; charset=utf-8';
    if (compressed?.has(file)) {
      const body = compressed.get(file);
      response.writeHead(200, { 'content-type': contentType, 'content-encoding': 'gzip', 'content-length': body.length });
      response.end(body);
      return;
    }
    fs.readFile(file, (error, contents) => {
      if (error) {
        response.writeHead(404).end();
        return;
      }
      response.writeHead(200, { 'content-type': contentType });
      response.end(contents);
    });
  });
  return new Promise(resolve => server.listen(0, '127.0.0.1', () => resolve(server)));
}

async function waitForSocket(url) {
  for (let attempt = 0; attempt < 100; attempt++) {
    try {
      const response = await fetch(new URL('/json/list', url.replace('ws://', 'http://')).toString());
      const pages = await response.json();
      const page = pages.find(candidate => candidate.type === 'page');
      if (page) return page.webSocketDebuggerUrl;
    } catch (_) {
      // The browser needs a moment to expose its debugging endpoint.
    }
    await new Promise(resolve => setTimeout(resolve, 50));
  }
  throw new Error('Timed out waiting for Chrome DevTools page');
}

async function waitFor(devtools, expression, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const result = await devtools.send('Runtime.evaluate', { expression, returnByValue: true });
    if (result.result && result.result.value) return result.result.value;
    await new Promise(resolve => setTimeout(resolve, 100));
  }
  throw new Error(`Timed out waiting for: ${expression}`);
}

async function evaluate(devtools, expression) {
  const result = await devtools.send('Runtime.evaluate', { expression, returnByValue: true });
  if (result.exceptionDetails) throw new Error(result.exceptionDetails.text || 'Runtime evaluation failed');
  return result.result.value;
}

// Compose's accessibility nodes expose the bounds of the rendered canvas controls, including
// controls inside shadow roots. Click those bounds through real browser input.
function accessibilityNodesExpression() {
  return `(() => {
    const collect = root => [...root.querySelectorAll('*')].flatMap(node => [
      ...(node.id === 'cmp_a11y_root' ? [...node.querySelectorAll('*')] : []),
      ...(node.shadowRoot ? collect(node.shadowRoot) : [])
    ]);
    return collect(document);
  })()`;
}

async function clickControl(devtools, label) {
  const point = await waitFor(devtools, `(() => {
    const nodes = ${accessibilityNodesExpression()}.filter(node =>
      node.getAttribute('aria-label') === ${JSON.stringify(label)} ||
      node.textContent.trim() === ${JSON.stringify(label)});
    const bounds = nodes.map(node => node.getBoundingClientRect()).filter(bounds => {
      const x = bounds.left + bounds.width / 2;
      const y = bounds.top + bounds.height / 2;
      return bounds.width && bounds.height && x >= 0 && x < innerWidth && y >= 0 && y < innerHeight;
    }).sort((a, b) => a.width * a.height - b.width * b.height);
    // A container with only one label can have the same text but extend over empty list space.
    const target = bounds[0];
    return target ? { x: target.left + target.width / 2, y: target.top + target.height / 2 } : null;
  })()`);
  await clickPoint(devtools, point);
}

async function clickPoint(devtools, point) {
  for (const type of ['mousePressed', 'mouseReleased']) {
    await devtools.send('Input.dispatchMouseEvent', { type, ...point, button: 'left', clickCount: 1 });
  }
}

// Inspect the browser's computed accessible name, including any contribution from the icon.
async function assertFavoriteAction(devtools, label) {
  await waitFor(devtools, `${accessibilityNodesExpression()}.some(node =>
    node.getAttribute('aria-label') === ${JSON.stringify(label)})`);
  const { nodes } = await devtools.send('Accessibility.getFullAXTree');
  const actions = nodes.filter(node =>
    !node.ignored && node.role?.value === 'button' && /to favorites|from favorites/i.test(node.name?.value));
  if (actions.length !== 1 || actions[0].name.value !== label || actions[0].description?.value === label) {
    throw new Error(`Expected one favorite button named "${label}" without a repeated description`);
  }
}

async function focusNativeEditor(devtools) {
  const focusExpression = `(() => {
    let active = document.activeElement;
    while (active?.shadowRoot?.activeElement) active = active.shadowRoot.activeElement;
    return active?.tagName === 'INPUT' || active?.tagName === 'TEXTAREA' || active?.classList.contains('compose-backing-field');
  })()`;
  const deadline = Date.now() + 15000;
  while (Date.now() < deadline) {
    const point = await evaluate(devtools, `(() => {
      const field = ${accessibilityNodesExpression()}.find(n => n.getAttribute('role') === 'textbox');
      const bounds = field?.getBoundingClientRect();
      return bounds?.width ? {x: bounds.left + bounds.width / 2, y: bounds.top + bounds.height / 2} : null;
    })()`);
    if (point) {
      for (const type of ['mousePressed', 'mouseReleased']) {
        await devtools.send('Input.dispatchMouseEvent', { type, ...point, button: 'left', clickCount: 1 });
      }
      if (await evaluate(devtools, focusExpression)) return;
    }
    await new Promise(resolve => setTimeout(resolve, 100));
  }
  throw new Error(`Timed out waiting for: ${focusExpression}`);
}

async function waitForRouteContent(devtools, hash, text) {
  return waitFor(devtools, `location.hash === ${JSON.stringify(hash)} &&
    ${accessibilityNodesExpression()}.some(node =>
      node.textContent.includes(${JSON.stringify(text)})) &&
    (${JSON.stringify(text)} === 'Production smoke fixture.' ||
      !${accessibilityNodesExpression()}.some(node =>
        node.textContent.includes('Production smoke fixture.'))) ? location.hash : ''`);
}

async function verifyCompactFilterForms(devtools) {
  await devtools.send('Emulation.setDeviceMetricsOverride', { width: 320, height: 844, deviceScaleFactor: 1, mobile: false });
  const forms = [];
  const inspect = async (screen, fieldIndex) => {
    const bounds = await waitFor(devtools, `(() => {
      const nodes = ${accessibilityNodesExpression()};
      const field = nodes.filter(n => n.getAttribute('role') === 'textbox')[${fieldIndex}]?.getBoundingClientRect();
      const saves = nodes.filter(n => n.getAttribute('aria-label') === 'Save' || n.textContent.trim() === 'Save')
        .map(n => n.getBoundingClientRect()).filter(b => b.width && b.height)
        .sort((a, b) => a.width * a.height - b.width * b.height);
      const save = saves[0];
      return innerWidth === 320 && field?.width && save && field.right <= innerWidth + 1 && save.right <= innerWidth + 1
        ? {field: field.toJSON(), save: save.toJSON(), viewport: [innerWidth, innerHeight]} : null;
    })()`);
    if (bounds.field.width < 240 || bounds.save.top < bounds.field.bottom - 1 || bounds.save.bottom > bounds.viewport[1]) {
      throw new Error(`Compact ${screen} saved-filter form is squeezed or obscured: ${JSON.stringify(bounds)}`);
    }
    forms.push({ screen, ...bounds });
    if (smokeEvidenceDir) {
      await fs.promises.mkdir(smokeEvidenceDir, { recursive: true });
      const screenshot = await devtools.send('Page.captureScreenshot', { format: 'png' });
      await fs.promises.writeFile(path.join(smokeEvidenceDir, `web-${screen}-filter-form.png`), Buffer.from(screenshot.data, 'base64'));
    }
  };
  await inspect('catalog', 0);
  await clickControl(devtools, 'Search');
  // Compose exposes text-field hints through semantics rather than DOM textContent.
  await waitFor(devtools, `location.hash === '#search' && ${accessibilityNodesExpression()}.filter(n => n.getAttribute('role') === 'textbox').length === 2`);
  await inspect('search', 1);
  await clickControl(devtools, 'Styles');
  await clickControl(devtools, 'Lager');
  // A dismissed popup can leave its menu as the only accessible surface over visible results.
  await waitForRouteContent(devtools, '#search', 'Web Smoke Lager');
  await waitFor(devtools, `!${accessibilityNodesExpression()}.some(n => n.textContent.trim() === 'All styles')`);
  await clickControl(devtools, 'Clear filters');
  await waitForRouteContent(devtools, '#search', 'Type at least two characters to search');
  await clickControl(devtools, 'Back');
  await waitForRouteContent(devtools, '#catalog', 'Browse');
  await clickControl(devtools, 'Browse');
  await waitForRouteContent(devtools, '#browse', 'Lager');
  await clickControl(devtools, 'Lager');
  await waitForRouteContent(devtools, '#browse/style/web-smoke-style', 'Web Smoke Lager');
  await inspect('browse', 0);
  await clickControl(devtools, 'Back');
  await waitForRouteContent(devtools, '#browse', 'Styles');
  await clickControl(devtools, 'Back');
  await waitForRouteContent(devtools, '#catalog', 'Browse');
  await devtools.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
  await waitFor(devtools, `${accessibilityNodesExpression()}.some(n => n.getAttribute('role') === 'textbox' && n.getBoundingClientRect().width > 320)`);
  return forms;
}

async function verifyBrowseHistory(devtools) {
  const category = '#browse/style/web-smoke-style';
  const detail = '#beer/web-smoke-1';
  const steps = [];
  const record = async (name, hash, text) => {
    try {
      steps.push({ name, hash: await waitForRouteContent(devtools, hash, text) });
    } catch (error) {
      const observed = await evaluate(devtools, 'location.hash');
      throw new Error(`Browse history step '${name}' expected ${hash}, observed ${observed}: ${error.message}`);
    }
  };
  await evaluate(devtools, 'history.back()');
  await record('catalog', '#catalog', 'Browse');
  await clickControl(devtools, 'Browse');
  await record('browse', '#browse', 'Lager');
  await clickControl(devtools, 'Lager');
  await record('category', category, 'Web Smoke Lager');
  await clickControl(devtools, 'Web Smoke Lager. Available');
  await record('detail', detail, 'Production smoke fixture.');
  await clickControl(devtools, 'Back');
  await record('in-app back to category', category, 'Web Smoke Lager');
  await clickControl(devtools, 'Back');
  await record('in-app back to browse', '#browse', 'Styles');
  await evaluate(devtools, 'history.forward()');
  await record('browser forward to category', category, 'Web Smoke Lager');
  await evaluate(devtools, 'history.forward()');
  await record('browser forward to detail', detail, 'Production smoke fixture.');
  await evaluate(devtools, 'history.back()');
  await record('browser back to category', category, 'Web Smoke Lager');
  await devtools.send('Page.reload');
  await record('reload category', category, 'Web Smoke Lager');
  await evaluate(devtools, 'history.back()');
  await record('browser back after reload', '#browse', 'Styles');
  await evaluate(devtools, 'history.forward()');
  await record('browser forward after reload', category, 'Web Smoke Lager');
  return steps;
}

// The outgoing editor and incoming preset share a name during navigation. Wait for the
// actual button to settle before sending a single click to the Compose canvas.
async function applySavedFilter(devtools) {
  const deadline = Date.now() + 15000;
  let previous;
  let stableSince;
  while (Date.now() < deadline) {
    const point = await evaluate(devtools, `(() => {
      if (location.hash !== '#saved-filters' || history.state !== null) return null;
      const nodes = ${accessibilityNodesExpression()};
      if (nodes.some(n => n.getAttribute('role') === 'textbox')) return null;
      const buttons = nodes.filter(n => n.getAttribute('role') === 'button' &&
        n.textContent.trim() === 'Smoke saved filter');
      if (buttons.length !== 1) return null;
      const b = buttons[0].getBoundingClientRect();
      if (!b.width || !b.height || b.left < 0 || b.top < 0 ||
          b.right > innerWidth || b.bottom > innerHeight) return null;
      return { x: b.left + b.width / 2, y: b.top + b.height / 2 };
    })()`);
    if (!point || point.x !== previous?.x || point.y !== previous?.y) {
      stableSince = Date.now();
    } else if (Date.now() - stableSince >= 200) {
      await clickPoint(devtools, point);
      // The list and the results have the same hash. Only applying a preset pushes a token.
      await waitFor(devtools, `location.hash === '#saved-filters' &&
        typeof history.state === 'string' && history.state.length > 0`);
      return;
    }
    previous = point;
    await new Promise(resolve => setTimeout(resolve, 100));
  }
  throw new Error('Saved-filter preset button did not settle on the list');
}

async function verifySavedFilterHistory(devtools) {
  const steps = [];
  const record = async (name, hash, text) => {
    try {
      steps.push({ name, hash: await waitForRouteContent(devtools, hash, text) });
    } catch (error) {
      const observed = await evaluate(devtools, 'location.hash');
      throw new Error(`Saved-filter history step '${name}' expected ${hash}, observed ${observed}: ${error.message}`);
    }
  };
  // Compose may replace the native editor while a near-end list is recomposing. Reacquire the
  // field bounds and replay the real click until the backing editor owns focus.
  await focusNativeEditor(devtools);
  await new Promise(resolve => setTimeout(resolve, 300));
  // Compose updates the backing field selection asynchronously. Wait for each edit to
  // reach the textbox before dispatching another character at a potentially stale caret.
  let typed = '';
  for (const text of 'Smoke saved filter') {
    await devtools.send('Input.dispatchKeyEvent', { type: 'keyDown', key: text });
    await devtools.send('Input.dispatchKeyEvent', { type: 'char', text, unmodifiedText: text });
    await devtools.send('Input.dispatchKeyEvent', { type: 'keyUp', key: text });
    typed += text;
    await waitFor(devtools, `${accessibilityNodesExpression()}.some(n =>
      n.getAttribute('role') === 'textbox' && n.textContent.includes(${JSON.stringify(typed)}))`);
  }
  await new Promise(resolve => setTimeout(resolve, 300));
  await clickControl(devtools, 'Save');
  await new Promise(resolve => setTimeout(resolve, 300));
  await clickControl(devtools, 'Saved filters');
  await record('preset list', '#saved-filters', 'Smoke saved filter');
  await applySavedFilter(devtools);
  await record('applied results', '#saved-filters', 'Web Smoke Lager');
  await waitFor(devtools, `!${accessibilityNodesExpression()}.some(n => n.textContent.trim() === 'Rename')`);
  await new Promise(resolve => setTimeout(resolve, 300));
  await clickControl(devtools, 'Web Smoke Lager. Available');
  await record('detail', '#beer/web-smoke-1', 'Production smoke fixture.');
  await clickControl(devtools, 'Back');
  await record('in-app back to results', '#saved-filters', 'Web Smoke Lager');
  await new Promise(resolve => setTimeout(resolve, 300));
  await clickControl(devtools, 'Back');
  await record('in-app back to preset list', '#saved-filters', 'Smoke saved filter');
  await evaluate(devtools, 'history.forward()');
  await record('browser forward to results', '#saved-filters', 'Web Smoke Lager');
  await evaluate(devtools, 'history.forward()');
  await record('browser forward to detail', '#beer/web-smoke-1', 'Production smoke fixture.');
  await evaluate(devtools, 'history.back()');
  await record('browser back to results', '#saved-filters', 'Web Smoke Lager');
  await evaluate(devtools, 'history.back()');
  await record('browser back to preset list', '#saved-filters', 'Smoke saved filter');
  await evaluate(devtools, 'history.forward()');
  await record('browser forward to results again', '#saved-filters', 'Web Smoke Lager');
  await devtools.send('Page.reload');
  await record('reload results falls back to preset list', '#saved-filters', 'Smoke saved filter');
  await evaluate(devtools, 'history.back()');
  await record('browser back after reload', '#saved-filters', 'Smoke saved filter');
  await evaluate(devtools, 'history.forward()');
  await record('browser forward after reload', '#saved-filters', 'Smoke saved filter');
  await evaluate(devtools, 'history.forward()');
  await record('detail survives reload of prior result entry', '#beer/web-smoke-1', 'Production smoke fixture.');
  await evaluate(devtools, 'history.back()');
  await record('old result token falls back to list', '#saved-filters', 'Smoke saved filter');
  await applySavedFilter(devtools);
  await record('reapply after reload', '#saved-filters', 'Web Smoke Lager');
  await evaluate(devtools, 'history.back()');
  await record('back after reapply', '#saved-filters', 'Smoke saved filter');
  if (smokeEvidenceDir) {
    const screenshot = await devtools.send('Page.captureScreenshot', { format: 'png' });
    await fs.promises.writeFile(path.join(smokeEvidenceDir, 'web-saved-filter-list.png'), Buffer.from(screenshot.data, 'base64'));
  }
  return steps;
}

const missingBeerCopy = {
  en: {
    title: 'Beer unavailable',
    message: 'This browser has not loaded this beer yet. Open the catalog to find beers.',
    action: 'Open catalog',
  },
  fr: {
    title: 'Bière indisponible',
    message: 'Ce navigateur n’a pas encore chargé cette bière. Ouvrez le catalogue pour trouver des bières.',
    action: 'Ouvrir le catalogue',
  },
  es: {
    title: 'Cerveza no disponible',
    message: 'Este navegador aún no ha cargado esta cerveza. Abre el catálogo para encontrar cervezas.',
    action: 'Abrir catálogo',
  },
};

async function waitForMissingBeer(devtools, hash, language = 'en') {
  const copy = missingBeerCopy[language];
  await waitForRouteContent(devtools, hash, copy.title);
  await waitForRouteContent(devtools, hash, copy.message);
  await waitFor(devtools, `${accessibilityNodesExpression()}.some(node =>
    node.textContent.trim() === ${JSON.stringify(copy.action)})`);
}

async function verifyIcons(devtools) {
  const result = await devtools.send('Runtime.evaluate', {
    awaitPromise: true,
    returnByValue: true,
    expression: `Promise.all([['icon', 32], ['apple-touch-icon', 180]].map(async ([rel, size]) => {
      const link = document.querySelector('link[rel="' + rel + '"]');
      const image = new Image();
      image.src = link.href;
      await image.decode();
      return image.naturalWidth === size && image.naturalHeight === size;
    }))`,
  });
  if (result.exceptionDetails || !result.result.value.every(Boolean)) {
    throw new Error('Browser could not decode the favicon and touch icon at their declared sizes');
  }
}

async function verifyOnboardingReload(devtools) {
  // Missing-link recovery bypasses welcome for its session but must not consume it.
  await devtools.send('Page.reload');
  await waitFor(devtools, `${accessibilityNodesExpression()}.some(n => n.textContent.includes('Find your next favorite.'))`);
  if (smokeEvidenceDir) {
    const screenshot = await devtools.send('Page.captureScreenshot', { format: 'png' });
    await fs.promises.writeFile(path.join(smokeEvidenceDir, 'web-onboarding.png'), Buffer.from(screenshot.data, 'base64'));
  }
  await clickControl(devtools, 'Skip');
  await waitForRouteContent(devtools, '#catalog', 'Web Smoke Lager');
  await waitFor(devtools, `JSON.parse(localStorage.getItem('billionbeers.completed_introduction_ids') || '[]').includes('welcome')`);
  await devtools.send('Page.reload');
  await waitForRouteContent(devtools, '#catalog', 'Web Smoke Lager');
  if (await evaluate(devtools, `${accessibilityNodesExpression()}.some(n => n.textContent.includes('Find your next favorite.'))`)) {
    throw new Error('Welcome returned after a completed onboarding reload');
  }
}

async function verifyColdMissingBeer(devtools, requests, browserVersion) {
  const hash = '#beer/web-smoke-1';
  const steps = [];
  await waitForMissingBeer(devtools, hash);
  steps.push({ name: 'cold uncached detail', hash: await evaluate(devtools, 'location.hash') });
  if (smokeEvidenceDir) {
    await fs.promises.mkdir(smokeEvidenceDir, { recursive: true });
    const screenshot = await devtools.send('Page.captureScreenshot', { format: 'png' });
    await fs.promises.writeFile(path.join(smokeEvidenceDir, 'web-missing-beer.png'), Buffer.from(screenshot.data, 'base64'));
  }
  // Fail only the first storage open in each new document. Retry must restore the deep link.
  const { identifier } = await devtools.send('Page.addScriptToEvaluateOnNewDocument', {
    source: `const openDatabase = indexedDB.open;
      indexedDB.open = function () {
        indexedDB.open = openDatabase;
        throw new Error('Storage probe failed');
      };`,
  });
  try {
    for (const [language, message, retry] of [
      ['fr', 'Impossible de démarrer Billion Beers', 'Réessayer'],
      ['es', 'No se pudo iniciar Billion Beers', 'Reintentar'],
      ['en', 'Unable to start Billion Beers', 'Retry'],
    ]) {
      await devtools.send('Emulation.setUserAgentOverride', {
        userAgent: browserVersion.userAgent,
        acceptLanguage: language,
      });
      await devtools.send('Page.reload');
      await waitForRouteContent(devtools, hash, message);
      await clickControl(devtools, retry);
      await waitForMissingBeer(devtools, hash, language);
      steps.push({ name: `uncached reload (${language})`, hash: await evaluate(devtools, 'location.hash') });
    }
  } finally {
    await devtools.send('Page.removeScriptToEvaluateOnNewDocument', { identifier });
  }
  const apiRequests = requests.filter(url => url.startsWith('https://brewbuddy.dev/'));
  if (apiRequests.length) throw new Error(`An uncached detail entry made API requests: ${JSON.stringify(apiRequests)}`);
  const historyLength = await evaluate(devtools, 'history.length');
  await clickControl(devtools, missingBeerCopy.en.action);
  await waitForRouteContent(devtools, '#catalog', 'Web Smoke Lager');
  if (await evaluate(devtools, 'history.length') !== historyLength) throw new Error('Missing-beer recovery added a browser history entry');
  steps.push({ name: 'open catalog', hash: await evaluate(devtools, 'location.hash'), apiRequestsBeforeRecovery: 0 });
  return steps;
}

async function verifyWarmMissingBeer(devtools) {
  const previous = '#browse/style/web-smoke-style';
  const missing = '#beer/web-smoke-missing';
  const steps = [];
  await evaluate(devtools, `location.hash = ${JSON.stringify(missing)}`);
  await waitForMissingBeer(devtools, missing);
  steps.push({ name: 'warm missing detail', hash: await evaluate(devtools, 'location.hash') });
  await evaluate(devtools, 'history.back()');
  await waitForRouteContent(devtools, previous, 'Web Smoke Lager');
  steps.push({ name: 'back from missing detail', hash: await evaluate(devtools, 'location.hash') });
  await evaluate(devtools, 'history.forward()');
  await waitForMissingBeer(devtools, missing);
  await devtools.send('Page.reload');
  await waitForMissingBeer(devtools, missing);
  steps.push({ name: 'forward and reload missing detail', hash: await evaluate(devtools, 'location.hash') });
  const historyLength = await evaluate(devtools, 'history.length');
  await clickControl(devtools, missingBeerCopy.en.action);
  await waitForRouteContent(devtools, '#catalog', 'Web Smoke Lager');
  if (await evaluate(devtools, 'history.length') !== historyLength) throw new Error('Warm missing-beer recovery added a browser history entry');
  await evaluate(devtools, 'history.back()');
  await waitForRouteContent(devtools, previous, 'Web Smoke Lager');
  await evaluate(devtools, 'history.forward()');
  await waitForRouteContent(devtools, '#catalog', 'Web Smoke Lager');
  steps.push({ name: 'recovery back/forward', hash: await evaluate(devtools, 'location.hash') });
  return steps;
}

function waitForExit(child, timeoutMs) {
  if (child.exitCode !== null || child.signalCode !== null) return Promise.resolve(true);
  return new Promise(resolve => {
    let settled = false;
    const finish = () => {
      if (settled) return;
      settled = true;
      clearTimeout(timeout);
      resolve(true);
    };
    const timeout = setTimeout(() => {
      if (settled) return;
      settled = true;
      resolve(false);
    }, timeoutMs);
    child.once('exit', finish);
  });
}

function signalChrome(chrome, signal) {
  if (process.platform === 'win32') {
    chrome.kill(signal);
    return;
  }
  try {
    process.kill(-chrome.pid, signal);
  } catch (error) {
    if (error.code !== 'ESRCH') throw error;
  }
}

async function closeServer(server) {
  if (!server.listening) return;
  await new Promise(resolve => server.close(resolve));
}

async function measureCatalog(devtools, url, compressed) {
  await devtools.send('Page.addScriptToEvaluateOnNewDocument', {
    source: `localStorage.setItem('billionbeers.completed_introduction_ids', '["welcome"]')`,
  });
  await devtools.send('Page.navigate', { url: url + '#catalog' });
  const label = 'Web Smoke Lager. Available';
  const sample = await waitFor(devtools, `(() => {
    if (location.hash !== '#catalog' || !${accessibilityNodesExpression()}.some(node => {
      if (node.getAttribute('aria-label') !== ${JSON.stringify(label)}) return false;
      const rect = node.getBoundingClientRect();
      return rect.width && rect.height && rect.top < innerHeight && rect.bottom > 0;
    })) return null;
    const catalogMs = Math.round(performance.now());
    const assets = performance.getEntriesByType('resource')
      .filter(entry => entry.name.startsWith(${JSON.stringify(url)}) && /\\.(js|wasm)$/.test(entry.name))
      .map(entry => ({
        file: decodeURIComponent(entry.name.slice(${url.length})),
        gzipBytes: entry.encodedBodySize,
        decodedBytes: entry.decodedBodySize,
        responseEndMs: Math.round(entry.responseEnd),
      }));
    return { catalogMs, assets };
  })()`, 30000);
  if (!sample.assets.some(asset => asset.file.endsWith('.js')) ||
      !sample.assets.some(asset => asset.file.endsWith('.wasm')) ||
      sample.assets.some(asset => !asset.decodedBytes ||
        asset.gzipBytes !== compressed.get(path.join(distribution, asset.file))?.length)) {
    throw new Error('Missing or inconsistent JavaScript or Wasm transfer evidence');
  }
  await clickControl(devtools, label);
  await waitForRouteContent(devtools, '#beer/web-smoke-1', 'Production smoke fixture.');
  const lastResponseMs = Math.max(...sample.assets.map(asset => asset.responseEndMs));
  return { ...sample, afterLastScriptOrWasmMs: sample.catalogMs - lastResponseMs };
}

async function measureStartup() {
  const { gzipSync } = require('node:zlib');
  const compressed = new Map();
  for (const name of fs.readdirSync(distribution, { recursive: true })) {
    if (/\.(html|js|wasm)$/.test(name)) {
      const file = path.join(distribution, name);
      compressed.set(file, gzipSync(fs.readFileSync(file), { level: 6 }));
    }
  }
  const samples = [];
  for (let i = 0; i < 5; i++) samples.push(await main(compressed));
  const times = samples.map(sample => sample.catalogMs).sort((a, b) => a - b);
  console.log(JSON.stringify({ network: 'unthrottled loopback', medianCatalogMs: times[Math.floor(times.length / 2)], samples }, null, 2));
}

async function main(compressed) {
  if (!fs.existsSync(path.join(distribution, 'index.html'))) {
    throw new Error(`Distribution entrypoint missing: ${distribution}`);
  }
  const server = await startServer(compressed);
  const port = server.address().port;
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'billionbeers-web-smoke-'));
  const chrome = spawn(browser, [
    '--headless=new', '--hide-scrollbars', '--use-angle=swiftshader',
    '--remote-debugging-port=0', `--user-data-dir=${profile}`, '--window-size=390,844', 'about:blank',
  ], { stdio: ['ignore', 'pipe', 'pipe'], detached: process.platform !== 'win32' });
  let output = '';
  let socket;
  let devtools;
  let browserVersion;
  let smokeError;
  const errors = [];
  const warnings = [];
  const requests = [];
  const collect = chunk => { output += chunk.toString(); };
  chrome.stdout.on('data', collect);
  chrome.stderr.on('data', collect);

  try {
    const debugging = await new Promise((resolve, reject) => {
      const deadline = Date.now() + 15000;
      const poll = () => {
        const match = output.match(/DevTools listening on (ws:\/\/[^\s]+)/);
        if (match) return resolve(match[1]);
        if (chrome.exitCode !== null) return reject(new Error(`Browser exited with code ${chrome.exitCode}`));
        if (Date.now() >= deadline) return reject(new Error(`Timed out starting browser: ${output}`));
        setTimeout(poll, 50);
      };
      poll();
    });
    const socketUrl = await waitForSocket(debugging);
    socket = new WebSocket(socketUrl);
    await new Promise((resolve, reject) => {
      socket.onopen = resolve;
      socket.onerror = reject;
    });
    devtools = new DevTools(socket);
    browserVersion = await devtools.send('Browser.getVersion');
    devtools.on('Runtime.exceptionThrown', event => {
      const details = event.exceptionDetails || {};
      errors.push(details.exception?.description || details.text || 'runtime exception');
    });
    devtools.on('Runtime.consoleAPICalled', event => {
      const values = (event.args || []).map(arg => arg.value ?? arg.description ?? '').join(' ');
      // Kotlin logs this compatibility warning as an error when Compose resources read Wasm
      // memory. Record the exact warning; every other console/runtime message still fails.
      if (event.type === 'error' && values === WASM_MEMORY_DEPRECATION) {
        warnings.push(values);
      } else if (values) {
        errors.push(`console.${event.type}: ${values}`);
      }
    });
    const interceptor = new FetchInterceptor(devtools, {
      fixtureResponse,
      onRequest: url => requests.push(url),
      onError: error => errors.push(error),
    });
    await devtools.send('Runtime.enable');
    await devtools.send('Page.enable');
    await devtools.send('Network.enable');
    await devtools.send('Fetch.enable', { patterns: [{ urlPattern: 'https://brewbuddy.dev/*', requestStage: 'Request' }] });
    await devtools.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
    await devtools.send('Emulation.setUserAgentOverride', { userAgent: browserVersion.userAgent, acceptLanguage: 'en' });
    if (compressed) {
      const sample = await measureCatalog(devtools, `http://127.0.0.1:${port}${prefix}`, compressed);
      await interceptor.drain();
      if (errors.length) throw new Error(`Unexpected browser errors: ${errors.join('; ')}`);
      return { browser: browserVersion.product, ...sample };
    }
    await devtools.send('Page.navigate', { url: `http://127.0.0.1:${port}${prefix}#beer/web-smoke-1` });
    const coldMissingBeer = await verifyColdMissingBeer(devtools, requests, browserVersion);
    await verifyIcons(devtools);
    await verifyOnboardingReload(devtools);
    const canvasExpression = `(() => {
      const findCanvas = root => {
        const direct = root.querySelector?.('canvas');
        if (direct) return direct;
        for (const element of root.querySelectorAll?.('*') || []) {
          if (element.shadowRoot) {
            const nested = findCanvas(element.shadowRoot);
            if (nested) return nested;
          }
        }
        return null;
      };
      return Boolean(findCanvas(document));
    })()`;
    await waitFor(devtools, canvasExpression);
    await new Promise(resolve => setTimeout(resolve, 3000));

    const compact = await evaluate(devtools, `(() => {
      const findCanvas = root => {
        const direct = root.querySelector?.('canvas');
        if (direct) return direct;
        for (const element of root.querySelectorAll?.('*') || []) {
          if (element.shadowRoot) {
            const nested = findCanvas(element.shadowRoot);
            if (nested) return nested;
          }
        }
        return null;
      };
      const root = document.querySelector('#root')?.getBoundingClientRect();
      const canvas = findCanvas(document)?.getBoundingClientRect();
      const findNodes = root => {
        const nodes = [...(root.querySelectorAll?.('*') || [])];
        const result = [];
        for (const node of nodes) {
          if (node.id === 'cmp_a11y_root') result.push(node);
          if (node.shadowRoot) result.push(...findNodes(node.shadowRoot));
        }
        return result;
      };
      const a11yNodes = findNodes(document);
      const a11yText = a11yNodes.map(node => node.textContent || '').join(' ');
      return { viewport: [innerWidth, innerHeight], root: [root?.width, root?.height], canvas: [canvas?.width, canvas?.height], hasFixture: a11yText.includes('Web Smoke Lager'), text: a11yText.slice(0, 1000), a11y: a11yNodes.map(node => node.outerHTML.slice(0, 1000)) };
    })()`);
    if (compact.root[0] < 300 || compact.root[1] < 600 || compact.canvas[0] < 300 || compact.canvas[1] < 600 || !compact.hasFixture) {
      throw new Error(`Compact Web smoke failed: ${JSON.stringify({ ...compact, requests, errors })}`);
    }
    const compactFilterForms = await verifyCompactFilterForms(devtools);
    await devtools.send('Input.dispatchMouseEvent', { type: 'mousePressed', x: 30, y: 110, button: 'left', clickCount: 1 });
    await devtools.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: 30, y: 110, button: 'left', clickCount: 1 });
    const route = await waitFor(devtools, `location.hash === '#beer/web-smoke-1' ? location.hash : ''`);
    if (route !== '#beer/web-smoke-1') throw new Error(`Beer interaction failed: ${route}`);
    await waitFor(devtools, `(() => {
      const findNodes = root => {
        const nodes = [...(root.querySelectorAll?.('*') || [])];
        const result = [];
        for (const node of nodes) {
          if (node.id === 'cmp_a11y_root') result.push(node);
          if (node.shadowRoot) result.push(...findNodes(node.shadowRoot));
        }
        return result;
      };
      return findNodes(document).some(node => (node.textContent || '').includes('Production smoke fixture.'))
        ? 'detail'
        : '';
    })()`);

    await assertFavoriteAction(devtools, 'Add to favorites');
    await clickControl(devtools, 'Add to favorites');
    await assertFavoriteAction(devtools, 'Remove from favorites');
    await clickControl(devtools, 'Remove from favorites');
    await assertFavoriteAction(devtools, 'Add to favorites');

    await devtools.send('Emulation.setDeviceMetricsOverride', { width: 1000, height: 850, deviceScaleFactor: 1, mobile: false });
    await new Promise(resolve => setTimeout(resolve, 300));
    const wide = await evaluate(devtools, `(() => {
      const findCanvas = root => {
        const direct = root.querySelector?.('canvas');
        if (direct) return direct;
        for (const element of root.querySelectorAll?.('*') || []) {
          if (element.shadowRoot) {
            const nested = findCanvas(element.shadowRoot);
            if (nested) return nested;
          }
        }
        return null;
      };
      const findNodes = root => {
        const nodes = [...(root.querySelectorAll?.('*') || [])];
        const result = [];
        for (const node of nodes) {
          if (node.id === 'cmp_a11y_root') result.push(node);
          if (node.shadowRoot) result.push(...findNodes(node.shadowRoot));
        }
        return result;
      };
      const root = document.querySelector('#root')?.getBoundingClientRect();
      const canvas = findCanvas(document)?.getBoundingClientRect();
      const a11yText = findNodes(document).map(node => node.textContent || '').join(' ');
      return {
        viewport: [innerWidth, innerHeight],
        root: [root?.width, root?.height],
        canvas: [canvas?.width, canvas?.height],
        hasCatalog: a11yText.includes('Web Smoke Lager'),
        hasDetail: a11yText.includes('Production smoke fixture.'),
        text: a11yText.slice(0, 1000),
      };
    })()`);
    if (
      wide.root[0] < 800 ||
      wide.root[1] < 600 ||
      wide.canvas[0] < 800 ||
      wide.canvas[1] < 600 ||
      !wide.hasCatalog ||
      !wide.hasDetail
    ) {
      throw new Error(`Wide Web smoke failed: ${JSON.stringify(wide)}`);
    }
    const wideRoute = await evaluate(devtools, 'location.hash');
    if (wideRoute !== route) throw new Error(`Wide resize changed route: ${wideRoute}`);
    await devtools.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
    await devtools.send('Page.reload');
    await waitForRouteContent(devtools, route, 'Production smoke fixture.');
    const browseHistory = await verifyBrowseHistory(devtools);
    const warmMissingBeer = await verifyWarmMissingBeer(devtools);
    const savedFilterHistory = await verifySavedFilterHistory(devtools);
    await interceptor.drain();
    if (errors.length) throw new Error(`Unexpected browser errors: ${errors.join('; ')}`);
    console.log(JSON.stringify({ distribution, url: `http://127.0.0.1:${port}${prefix}`, browser: browserVersion.product, coldMissingBeer, compact, compactFilterForms, route, wide, wideRoute, cachedDetailReload: route, browseHistory, warmMissingBeer, savedFilterHistory, warnings, errors }, null, 2));
  } catch (error) {
    smokeError = error;
    throw error;
  } finally {
    if (smokeError) {
      await writeFailureEvidence({ devtools, browserVersion, errors, requests, smokeError });
    }
    if (devtools) {
      await devtools.send('Browser.close').catch(() => {});
    }
    socket?.close();
    signalChrome(chrome, 'SIGTERM');
    if (!(await waitForExit(chrome, 5000))) {
      signalChrome(chrome, 'SIGKILL');
      await waitForExit(chrome, 1000);
    }
    await closeServer(server);
    try {
      fs.rmSync(profile, { recursive: true, force: true, maxRetries: 20, retryDelay: 250 });
    } catch (cleanupError) {
      const message = `Web production smoke cleanup failed: ${cleanupError.message}`;
      if (smokeError) {
        console.error(message);
      } else {
        throw cleanupError;
      }
    }
  }
}

(process.argv[3] === '--startup' ? measureStartup() : main()).catch(error => {
  console.error(`Web production smoke failed: ${error.message}`);
  process.exitCode = 1;
});
