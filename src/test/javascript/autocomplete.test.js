"use strict";
const {test} = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const path = require("node:path");

function setup() {
  const pending = [], requests = [];
  const inputs = Object.fromEntries(["origin", "destination"].map(type => [type, {
    value: "",
    addEventListener(event, handler) { this.handler = handler; },
    type(value) { this.value = value; this.handler(); }
  }]));
  const lists = {}, statuses = {};
  for (const type of Object.keys(inputs)) {
    lists[`${type}-suggestions`] = {children: [], replaceChildren() { this.children = []; }, append(child) { this.children.push(child); }};
    statuses[`${type}-suggestion-status`] = {textContent: ""};
  }
  const document = {
    getElementById(id) { return id === "trip-form" ? {elements: {namedItem: name => inputs[name]}} : lists[id] || statuses[id]; },
    createElement() { return {}; }
  };
  const context = {
    document, URLSearchParams, AbortController,
    setTimeout(callback) { const timer = {callback}; pending.push(timer); return timer; },
    clearTimeout(timer) { if (timer) timer.cancelled = true; },
    fetch(url, options) { return new Promise(resolve => requests.push({url, signal: options.signal, resolve})); }
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "static", "autocomplete.js"), "utf8"), context);
  return {inputs, lists, statuses, requests, fire() { const timer = pending.shift(); if (timer && !timer.cancelled) timer.callback(); }};
}

async function settle() {
  await new Promise(resolve => setImmediate(resolve));
}

test("debounces input and displays local suggestions for both fields", async () => {
  const ui = setup();
  ui.inputs.origin.type("N");
  ui.inputs.origin.type("Ne");
  ui.inputs.origin.type("New");
  ui.fire(); ui.fire();
  assert.equal(ui.requests.length, 1);
  assert.equal(ui.requests[0].url, "/api/location-suggestions?query=New&type=origin");
  ui.requests[0].resolve({ok: true, json: async () => [{value: "JFK", label: "Kennedy Airport"}]});
  await settle();
  assert.equal(ui.lists["origin-suggestions"].children[0].value, "JFK");
  ui.inputs.destination.type("Ba");
  ui.fire();
  assert.equal(ui.requests[1].url, "/api/location-suggestions?query=Ba&type=destination");
  ui.requests[1].resolve({ok: true, json: async () => [{value: "Barcelona, Spain", label: "Barcelona, Spain"}]});
  await settle();
  assert.equal(ui.lists["destination-suggestions"].children[0].value, "Barcelona, Spain");
});

test("ignores stale responses and preserves manually entered text on failure", async () => {
  const ui = setup();
  ui.inputs.destination.type("Pa"); ui.fire();
  ui.inputs.destination.type("Paris"); ui.fire();
  assert.equal(ui.requests[0].signal.aborted, true);
  ui.requests[1].resolve({ok: false, json: async () => ({message: "Location data is loading; enter a location manually."})});
  ui.requests[0].resolve({ok: true, json: async () => [{value: "Old", label: "Old"}]});
  await settle();
  assert.equal(ui.lists["destination-suggestions"].children.length, 0);
  assert.match(ui.statuses["destination-suggestion-status"].textContent, /loading/);
  assert.equal(ui.inputs.destination.value, "Paris");
  ui.inputs.destination.type("");
  assert.equal(ui.statuses["destination-suggestion-status"].textContent, "");
});
