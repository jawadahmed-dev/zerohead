// Say which system this is before the first paint, so that the page shows one download button.
// A system zerohead has no installer for gets no answer, and the page shows every download.
(function () {
  var hints = navigator.userAgentData;
  var name = ((hints && hints.platform) || "") + " " + navigator.userAgent;
  var system = "";
  if (/iphone|ipad|ipod|android|mobile/i.test(name)) system = "phone";
  // An iPad says it is a Mac, and a Mac has no touch screen.
  else if (/mac/i.test(name)) system = navigator.maxTouchPoints > 1 ? "phone" : "macos";
  else if (/windows/i.test(name)) system = "windows";
  else if (/linux/i.test(name) && !/cros|aarch64|armv/i.test(name)) system = "linux";
  if (system) document.documentElement.dataset.system = system;
})();
