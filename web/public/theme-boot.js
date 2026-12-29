// Sets the look and the theme the owner picked in Settings on <html> before the first paint. A plain
// script file (no inline script, so the hosted app's policy holds), loaded in <head> before the
// stylesheet. web/src/lib/theme.ts does the same when a choice changes; a unit test keeps the keys
// and the colours of both files in step.
(function () {
  var KEY = "zerohead.theme";
  var LOOK_KEY = "zerohead.design";
  var PAGE = {
    ashfall: { dark: "#151413", light: "#f3f0ec" },
    photocopy: { dark: "#0d0d0d", light: "#f4f2ec" },
  };
  var choice = null;
  var look = null;
  try {
    choice = window.localStorage.getItem(KEY);
    look = window.localStorage.getItem(LOOK_KEY);
  } catch (e) {
    // Storage cannot be read: the system's theme and the first look apply.
  }
  if (choice === "dark" || choice === "light") document.documentElement.setAttribute("data-theme", choice);
  else choice = null;
  if (look === "photocopy") document.documentElement.setAttribute("data-design", look);
  else look = "ashfall";
  var metas = document.querySelectorAll('meta[name="theme-color"]');
  for (var i = 0; i < metas.length; i++) {
    var system = metas[i].media.indexOf("light") >= 0 ? "light" : "dark";
    metas[i].setAttribute("content", PAGE[look][choice || system]);
  }
})();
