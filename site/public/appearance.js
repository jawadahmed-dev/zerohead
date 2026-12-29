// Apply the saved look, and light or dark, before the first paint, without inline code or external requests.
(function () {
  try {
    var root = document.documentElement;
    var theme = localStorage.getItem("zerohead.theme");
    if (theme === "light" || theme === "dark") root.dataset.theme = theme;
    if (localStorage.getItem("zerohead.design") === "photocopy") root.dataset.design = "photocopy";
  } catch {
    // The first look and the system's choice work without storage.
  }
})();
