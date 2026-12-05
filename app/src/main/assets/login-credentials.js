(() => {
  "use strict";
  if (window !== window.top || location.origin !== "https://linux.do" || /^\/apps(?:\/|$)/.test(location.pathname) ||
      !window.KudoSavedLogin || window.__kudoLoginMemory) return;
  const bridge = window.KudoSavedLogin;
  const doc = crypto.randomUUID ? crypto.randomUUID() : Date.now().toString(36) + "-" + Math.random().toString(36).slice(2);
  let enabled = false, selected = null, lastFill = null, readyInput = null, attempt = 0, proof = null, lastXhr = null;
  const responses = new WeakMap(), requests = new WeakMap();
  const originalFetch = window.fetch, originalJson = Response.prototype.json, originalText = Response.prototype.text;
  const originalOpen = XMLHttpRequest.prototype.open, originalSend = XMLHttpRequest.prototype.send;
  const originalSubmit = HTMLFormElement.prototype.submit;
  const send = (type, extra = {}) => bridge.postMessage(JSON.stringify({ type, doc, url: location.href, attempt, ...extra }));
  const endpoint = value => {
    try { const u = new URL(value, location.href); return u.origin === "https://linux.do" && u.pathname === "/session"; }
    catch (_) { return false; }
  };
  const inputs = () => {
    const login = document.getElementById("login-account-name"), password = document.getElementById("login-account-password");
    return login instanceof HTMLInputElement && password instanceof HTMLInputElement ? { login, password } : null;
  };
  const change = (input, value) => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value").set.call(input, value);
    input.dispatchEvent(new Event("input", { bubbles: true }));
    input.dispatchEvent(new Event("change", { bubbles: true }));
  };
  const fill = force => {
    const fields = inputs();
    if (!enabled || !selected || !fields || fields.login.disabled || fields.password.disabled) return;
    if (!force && (fields.login.value || fields.password.value)) return;
    change(fields.login, selected.login); change(fields.password, selected.password);
    lastFill = selected;
  };
  bridge.onmessage = event => {
    try {
      const data = JSON.parse(event.data);
      if (data.doc !== doc) return;
      if (data.type === "forget") {
        const fields = inputs();
        if (fields && lastFill && fields.login.value === lastFill.login && fields.password.value === lastFill.password) {
          change(fields.login, ""); change(fields.password, "");
        }
        lastFill = null; selected = null; enabled = false; proof = null; return;
      }
      if (data.type !== "config") return;
      enabled = data.enabled === true;
      selected = enabled && typeof data.login === "string" && typeof data.password === "string" ? data : null;
      if (!enabled) { proof = null; lastFill = null; }
      fill(data.overwrite === true);
    } catch (_) {}
  };
  const ready = () => {
    const fields = inputs();
    if (fields && fields.login !== readyInput) { readyInput = fields.login; send("ready"); }
  };
  const begin = () => { attempt++; proof = null; send("attempt"); return attempt; };
  const user = value => {
    if (!value || typeof value !== "object" || value.error || value.requires_second_factor) return null;
    const u = value.user || value.current_user || value;
    return Number.isInteger(u.id) && u.id > 0 && typeof u.username === "string" && u.username.length > 0 ? u : null;
  };
  const record = (value, sequence) => { if (enabled && sequence === attempt) proof = user(value); };
  function observedFetch(...args) {
    let sequence = null;
    try {
      const request = args[0], method = args[1]?.method || (request instanceof Request ? request.method : "GET");
      if (enabled && method.toUpperCase() === "POST" && endpoint(request instanceof Request ? request.url : request)) sequence = begin();
    } catch (_) {}
    const task = originalFetch.apply(this, args);
    if (sequence !== null) task.then(response => {
      if (response.ok && endpoint(response.url)) responses.set(response, sequence);
    }, () => {});
    return task;
  }
  function observedJson(...args) {
    const task = originalJson.apply(this, args), sequence = responses.get(this);
    if (sequence !== undefined) task.then(value => record(value, sequence), () => {});
    return task;
  }
  function observedText(...args) {
    const task = originalText.apply(this, args), sequence = responses.get(this);
    if (sequence !== undefined) task.then(value => { try { record(JSON.parse(value), sequence); } catch (_) {} }, () => {});
    return task;
  }
  function observedOpen(method, url, ...args) {
    requests.set(this, { eligible: String(method).toUpperCase() === "POST" && endpoint(url) });
    return originalOpen.call(this, method, url, ...args);
  }
  function observedSend(...args) {
    const info = requests.get(this);
    if (enabled && info?.eligible) { info.sequence = begin(); lastXhr = this; }
    return originalSend.apply(this, args);
  }
  function observedSubmit(...args) {
    try {
      if (enabled && this.id === "hidden-login-form" && new URL(this.action, location.href).origin === "https://linux.do") {
        const info = lastXhr && requests.get(lastXhr);
        if (info?.sequence === attempt && lastXhr.readyState === 4 && lastXhr.status >= 200 && lastXhr.status < 300) {
          record(lastXhr.responseType === "json" ? lastXhr.response : JSON.parse(lastXhr.responseText), info.sequence);
        }
        const login = this.querySelector('input[name="username"]')?.value?.trim();
        const password = this.querySelector('input[name="password"]')?.value;
        if (proof && login && password && (login.includes("@") || login.toLowerCase() === proof.username.toLowerCase())) {
          send("authenticated", { accountId: proof.id, username: proof.username, login, password });
          proof = null;
        }
      }
    } catch (_) {}
    return originalSubmit.apply(this, args);
  }
  window.fetch = observedFetch; Response.prototype.json = observedJson; Response.prototype.text = observedText;
  XMLHttpRequest.prototype.open = observedOpen; XMLHttpRequest.prototype.send = observedSend;
  HTMLFormElement.prototype.submit = observedSubmit;
  const observer = new MutationObserver(ready);
  observer.observe(document, { childList: true, subtree: true });
  ready();
  window.__kudoLoginMemory = { isEnabled() { return enabled; }, refresh() { readyInput = null; ready(); }, close() {
    enabled = false; selected = null; lastFill = null; proof = null; lastXhr = null; observer.disconnect(); bridge.onmessage = null;
    if (window.fetch === observedFetch) window.fetch = originalFetch;
    if (Response.prototype.json === observedJson) Response.prototype.json = originalJson;
    if (Response.prototype.text === observedText) Response.prototype.text = originalText;
    if (XMLHttpRequest.prototype.open === observedOpen) XMLHttpRequest.prototype.open = originalOpen;
    if (XMLHttpRequest.prototype.send === observedSend) XMLHttpRequest.prototype.send = originalSend;
    if (HTMLFormElement.prototype.submit === observedSubmit) HTMLFormElement.prototype.submit = originalSubmit;
  } };
})();
