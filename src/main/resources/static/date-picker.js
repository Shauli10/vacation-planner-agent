"use strict";
(() => {
  const form = document.getElementById("trip-form");
  for (const name of ["startDate", "endDate"]) {
    const input = form.elements.namedItem(name);
    input.addEventListener("click", () => {
      if (typeof input.showPicker !== "function" || input.disabled || input.readOnly) return;
      try {
        input.showPicker();
      } catch (error) {
        console.warn("Could not open the date picker; use the browser's date control.", error);
      }
    });
  }
})();
