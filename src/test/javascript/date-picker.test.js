"use strict";
const {test} = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const path = require("node:path");

function setup(showPicker) {
  const inputs = Object.fromEntries(["startDate", "endDate"].map(name => [name, {
    addEventListener(event, handler) { assert.equal(event, "click"); this.click = handler; },
    showPicker
  }]));
  const warnings = [];
  const document = {getElementById: () => ({elements: {namedItem: name => inputs[name]}})};
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "static", "date-picker.js"), "utf8"),
    {document, console: {warn: (...args) => warnings.push(args)}});
  return {inputs, warnings};
}

test("clicking either date opens its native picker", () => {
  const opened = [];
  const ui = setup(function() { opened.push(this); });
  ui.inputs.startDate.click();
  ui.inputs.endDate.click();
  assert.deepEqual(opened, [ui.inputs.startDate, ui.inputs.endDate]);
});

test("leaves unsupported or non-editable inputs usable without calling showPicker", () => {
  const unavailable = setup(undefined);
  unavailable.inputs.startDate.click();
  assert.equal(unavailable.warnings.length, 0);
  const ui = setup(() => assert.fail("non-editable field opened"));
  ui.inputs.startDate.disabled = true;
  ui.inputs.endDate.readOnly = true;
  ui.inputs.startDate.click();
  ui.inputs.endDate.click();
});

test("reports native picker failures without breaking the form", () => {
  const ui = setup(() => { throw new Error("picker unavailable"); });
  ui.inputs.startDate.click();
  assert.equal(ui.warnings.length, 1);
});
