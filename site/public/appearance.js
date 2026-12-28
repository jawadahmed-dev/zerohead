// Apply the saved choice of light or dark before the first paint, without inline code or external requests.
(function () {
  try {
    var theme = localStorage.getItem("zerohead.theme");
    if (theme === "light" || theme === "dark") document.documentElement.dataset.theme = theme;
    localStorage.removeItem("zerohead.design");
  } catch {
    // The system's choice works without storage.
  }
})();
