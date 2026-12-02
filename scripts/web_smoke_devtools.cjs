class DevTools {
  constructor(socket, timeoutMs = 15000) {
    this.socket = socket;
    this.timeoutMs = timeoutMs;
    this.connectionError = null;
    this.nextId = 1;
    this.pending = new Map();
    this.events = new Map();
    socket.onmessage = event => {
      const message = JSON.parse(event.data);
      if (message.id) {
        const pending = this.pending.get(message.id);
        if (!pending) return;
        this.pending.delete(message.id);
        if (message.error) {
          const error = new Error(message.error.message);
          error.code = message.error.code;
          pending.reject(error);
        } else pending.resolve(message.result);
        return;
      }
      const listeners = this.events.get(message.method) || [];
      for (const listener of listeners) listener(message.params || {});
    };
    // Chrome can close the connection before acknowledging Browser.close. Settle requests
    // so the caller reaches process termination and temporary-profile cleanup either way.
    socket.onclose = () => this.failConnection(new Error('DevTools connection closed'));
    socket.onerror = () => this.failConnection(new Error('DevTools connection error'));
  }

  failConnection(error) {
    this.connectionError = error;
    for (const pending of this.pending.values()) pending.reject(error);
  }

  send(method, params = {}) {
    if (this.connectionError) return Promise.reject(this.connectionError);
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      const finish = (error, result) => {
        clearTimeout(timeout);
        this.pending.delete(id);
        if (error) reject(error);
        else resolve(result);
      };
      const timeout = setTimeout(() => finish(new Error(`Timed out waiting for DevTools ${method}`)), this.timeoutMs);
      this.pending.set(id, {
        resolve: result => finish(null, result),
        reject: error => finish(error),
      });
      try {
        this.socket.send(JSON.stringify({ id, method, params }));
      } catch (error) {
        finish(error);
      }
    });
  }

  on(method, listener) {
    const listeners = this.events.get(method) || [];
    listeners.push(listener);
    this.events.set(method, listeners);
  }
}

// Navigation can cancel a fetch before or after Fetch.requestPaused. Keep short-lived cancellation
// IDs so a stale interception is ignored only when Network confirms this exact request was canceled.
class FetchInterceptor {
  constructor(devtools, { fixtureResponse, onRequest, onError, cancellationWaitMs = 1000 }) {
    this.devtools = devtools;
    this.fixtureResponse = fixtureResponse;
    this.onRequest = onRequest;
    this.onError = onError;
    this.cancellationWaitMs = cancellationWaitMs;
    this.requests = new Map();
    this.recentlyCanceledRequests = new Map();
    this.pending = new Set();
    devtools.on('Network.loadingFailed', event => {
      const state = this.requests.get(event.requestId);
      if (state && event.canceled === true) {
        state.canceled = true;
        state.notify?.();
      } else if (event.canceled === true && event.requestId) {
        this.rememberCanceledRequest(event.requestId);
      }
    });
    devtools.on('Fetch.requestPaused', event => this.start(event));
  }

  start(event) {
    const state = { canceled: false, notify: null };
    if (event.networkId) {
      const canceledAt = this.recentlyCanceledRequests.get(event.networkId);
      if (canceledAt !== undefined) {
        this.recentlyCanceledRequests.delete(event.networkId);
        state.canceled = Date.now() - canceledAt <= this.cancellationWaitMs;
      }
      this.requests.set(event.networkId, state);
    }
    const work = this.handle(event, state).catch(error => {
      this.onError(`intercept ${event.request.url}: ${error.message}`);
    });
    this.pending.add(work);
    work.finally(() => {
      this.pending.delete(work);
      if (event.networkId && this.requests.get(event.networkId) === state) {
        this.requests.delete(event.networkId);
      }
    });
  }

  rememberCanceledRequest(requestId) {
    const now = Date.now();
    for (const [id, canceledAt] of this.recentlyCanceledRequests) {
      if (now - canceledAt > this.cancellationWaitMs) this.recentlyCanceledRequests.delete(id);
    }
    if (this.recentlyCanceledRequests.size >= 1024) {
      this.recentlyCanceledRequests.delete(this.recentlyCanceledRequests.keys().next().value);
    }
    this.recentlyCanceledRequests.set(requestId, now);
  }

  async handle(event, state) {
    this.onRequest(event.request.url);
    try {
      if (event.request.url.startsWith('https://brewbuddy.dev/')) {
        const fixture = await this.fixtureResponse(event.request.url);
        await this.devtools.send('Fetch.fulfillRequest', {
          requestId: event.requestId,
          responseCode: fixture.status,
          responseHeaders: Object.entries(fixture.headers).map(([name, value]) => ({ name, value })),
          body: Buffer.from(fixture.body).toString('base64'),
        });
      } else {
        await this.devtools.send('Fetch.continueRequest', { requestId: event.requestId });
      }
    } catch (error) {
      if (error.code !== -32602 || error.message !== 'Invalid InterceptionId.' || !event.networkId) throw error;
      if (!state.canceled) {
        await new Promise(resolve => {
          const timeout = setTimeout(resolve, this.cancellationWaitMs);
          state.notify = () => { clearTimeout(timeout); resolve(); };
        });
      }
      if (!state.canceled) throw error;
    }
  }

  async drain() {
    while (this.pending.size) await Promise.all([...this.pending]);
  }
}

module.exports = { DevTools, FetchInterceptor };
