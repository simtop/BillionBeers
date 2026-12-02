const assert = require('node:assert/strict');
const { test } = require('node:test');
const { DevTools, FetchInterceptor } = require('./web_smoke_devtools.cjs');

function connection(timeoutMs = 10) {
  const socket = {
    sent: [],
    send(data) { this.sent.push(JSON.parse(data)); },
    reply(message) { this.onmessage({ data: JSON.stringify(message) }); },
  };
  return { socket, client: new DevTools(socket, timeoutMs) };
}

// A broken transport must fail this assertion instead of leaving the test waiting forever.
async function failureWithinDeadline(request, expected) {
  let timer;
  const outcome = request.then(() => 'resolved', error => error.message);
  try {
    const result = await Promise.race([
      outcome,
      new Promise(resolve => { timer = setTimeout(() => resolve('request never settled'), 100); }),
    ]);
    assert.match(result, expected);
  } finally {
    clearTimeout(timer);
  }
}

test('normal replies and protocol errors settle and release requests', async () => {
  const { socket, client } = connection();
  const success = client.send('Browser.getVersion');
  socket.reply({ id: socket.sent[0].id, result: { product: 'Chrome' } });
  assert.deepEqual(await success, { product: 'Chrome' });
  const failure = client.send('Unknown.command');
  socket.reply({ id: socket.sent[1].id, error: { code: -32601, message: 'Unknown command' } });
  await assert.rejects(failure, error => error.message === 'Unknown command' && error.code === -32601);
  assert.equal(client.pending.size, 0);
});

function interception() {
  const { socket, client } = connection(250);
  const errors = [];
  const requests = [];
  const interceptor = new FetchInterceptor(client, {
    fixtureResponse: () => ({ status: 200, headers: {}, body: '[]' }),
    onRequest: url => requests.push(url),
    onError: error => errors.push(error),
    cancellationWaitMs: 20,
  });
  const pause = (networkId = 'network-1') => socket.reply({
    method: 'Fetch.requestPaused',
    params: { requestId: 'interception-1', networkId, request: { url: 'https://brewbuddy.dev/beers' } },
  });
  const canceled = (requestId = 'network-1') => socket.reply({
    method: 'Network.loadingFailed', params: { requestId, canceled: true },
  });
  const reject = () => socket.reply({
    id: socket.sent[0].id, error: { code: -32602, message: 'Invalid InterceptionId.' },
  });
  return { socket, interceptor, errors, requests, pause, canceled, reject };
}

test('canceled intercepted requests tolerate a stale interception, in either event order', async () => {
  for (const cancelFirst of [true, false]) {
    const fixture = interception();
    if (cancelFirst) fixture.canceled();
    fixture.pause();
    await Promise.resolve();
    if (!cancelFirst) {
      fixture.canceled();
    }
    fixture.reject();
    await fixture.interceptor.drain();
    assert.deepEqual(fixture.errors, []);
    assert.deepEqual(fixture.requests, ['https://brewbuddy.dev/beers']);
  }
});

test('a cancellation for another request does not silence a stale interception', async () => {
  const fixture = interception();
  fixture.canceled('another-request');
  fixture.pause();
  await Promise.resolve();
  fixture.reject();
  await fixture.interceptor.drain();
  assert.match(fixture.errors[0], /Invalid InterceptionId/);
});

test('a stale interception without matching cancellation remains a failure', async () => {
  for (const networkId of ['network-1', null]) {
    const fixture = interception();
    fixture.pause(networkId);
    await Promise.resolve();
    fixture.canceled('another-request');
    fixture.reject();
    await fixture.interceptor.drain();
    assert.match(fixture.errors[0], /Invalid InterceptionId/);
  }
});

test('other protocol failures are not hidden by request cancellation', async () => {
  const fixture = interception();
  fixture.pause();
  await Promise.resolve();
  fixture.canceled();
  fixture.socket.reply({ id: fixture.socket.sent[0].id, error: { code: -32602, message: 'Other failure' } });
  await fixture.interceptor.drain();
  assert.match(fixture.errors[0], /Other failure/);
});

test('requests outside the fixture origin continue without a fixture response', async () => {
  const fixture = interception();
  fixture.socket.reply({
    method: 'Fetch.requestPaused',
    params: {
      requestId: 'external-1',
      networkId: 'network-external',
      request: { url: 'https://other.example/test' },
    },
  });
  assert.equal(fixture.socket.sent[0].method, 'Fetch.continueRequest');
  assert.deepEqual(fixture.socket.sent[0].params, { requestId: 'external-1' });
  fixture.socket.reply({ id: fixture.socket.sent[0].id, result: {} });
  await fixture.interceptor.drain();
  assert.deepEqual(fixture.requests, ['https://other.example/test']);
  assert.deepEqual(fixture.errors, []);
});

test('socket closure before Browser.close acknowledgement settles every request', async () => {
  const { socket, client } = connection();
  const closing = failureWithinDeadline(client.send('Browser.close'), /connection closed/);
  const pending = failureWithinDeadline(client.send('Runtime.evaluate'), /connection closed/);
  socket.onclose?.();
  await Promise.all([closing, pending]);
  assert.equal(client.pending.size, 0);
  await assert.rejects(client.send('Page.enable'), /connection closed/);
  assert.equal(socket.sent.length, 2);
});

test('an unresponsive connection times out with the command name', async () => {
  const { socket, client } = connection();
  await failureWithinDeadline(client.send('Browser.close'), /Timed out.*Browser.close/);
  assert.equal(client.pending.size, 0);
  socket.reply({ id: socket.sent[0].id, result: {} });
  assert.equal(client.pending.size, 0);
});

test('socket errors reject outstanding requests', async () => {
  const { socket, client } = connection();
  const failure = failureWithinDeadline(client.send('Page.enable'), /connection error/);
  socket.onerror?.();
  await failure;
  assert.equal(client.pending.size, 0);
});

test('a synchronous send failure releases its request', async () => {
  const { socket, client } = connection();
  socket.send = () => { throw new Error('Socket is not open'); };
  await assert.rejects(client.send('Page.enable'), /Socket is not open/);
  assert.equal(client.pending.size, 0);
});

test('protocol events do not settle unrelated pending requests', async () => {
  const { socket, client } = connection();
  const events = [];
  client.on('Page.loadEventFired', event => events.push(event));
  const request = client.send('Page.enable');
  socket.reply({ method: 'Page.loadEventFired', params: { timestamp: 7 } });
  assert.deepEqual(events, [{ timestamp: 7 }]);
  assert.equal(client.pending.size, 1);
  socket.reply({ id: socket.sent[0].id, result: {} });
  await request;
});
