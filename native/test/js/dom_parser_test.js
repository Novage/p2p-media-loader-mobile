// DOMParser (src/polyfills/dom_parser.js) over the embedded xmldom, and
// natives.commonJs (src/modules.c), which engine_test.c gives the tests as
// the global commonJs.

test("commonJs gives an embedded file as a function of Node's wrapper", () => {
  const module = { exports: {} };
  const file = commonJs("conventions.js");
  assertEquals(typeof file, "function", "the wrapper");
  file(module.exports, undefined, module);
  assertEquals(
    module.exports.NAMESPACE.XML,
    "http://www.w3.org/XML/1998/namespace",
  );
  // A second call compiles the file again: the require of dom_parser.js
  // keeps each file's exports.
  assertEquals(commonJs("conventions.js") === file, false, "a new function");
});

test("commonJs refuses a file that it does not have", () => {
  assertThrows(ReferenceError, () => commonJs("index.js"), "index.js");
  assertThrows(ReferenceError, () => commonJs("dom"), "a name with no .js");
});

test("an error in a file names the file and the line", () => {
  // conventions.js runs its own code: a bad `exports` fails at its first
  // assignment, on its own line, not on one of the wrapper.
  let stack = "";
  try {
    commonJs("conventions.js")(undefined, undefined, undefined);
  } catch (error) {
    stack = String(error.stack);
  }
  const line = /conventions\.js:(\d+)/.exec(stack);
  assertEquals(line !== null, true, `the file in ${stack}`);
  assertEquals(Number(line[1]) > 1, true, "a line of the file");
});

test("DOMParser is a global as in a browser", () => {
  const property = Object.getOwnPropertyDescriptor(globalThis, "DOMParser");
  assertEquals(property.enumerable, false, "enumerable");
  assertEquals(property.writable, true, "writable");
  assertEquals(window.DOMParser, DOMParser, "on window");
});

test("DOMParser gives the DOM that the core's MPD parser reads", () => {
  const document = new DOMParser().parseFromString(
    '<?xml version="1.0"?>\n' +
      '<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static">' +
      '<Period id="p0"><BaseURL>a/</BaseURL>' +
      '<AdaptationSet mimeType="video/mp4"/><AdaptationSet mimeType="audio/mp4"/>' +
      "</Period></MPD>",
    "application/xml",
  );
  const mpd = document.documentElement;
  assertEquals(mpd.tagName, "MPD", "tagName");
  assertEquals(mpd.localName, "MPD", "localName");
  assertEquals(mpd.nodeType, 1, "nodeType");
  assertEquals(mpd.getAttribute("type"), "static", "getAttribute");
  const attributes = Array.from(mpd.attributes, (a) => `${a.name}=${a.value}`);
  assertEquals(
    attributes.join(" "),
    "xmlns=urn:mpeg:dash:schema:mpd:2011 type=static",
    "attributes",
  );
  const period = mpd.childNodes[0];
  assertEquals(period.tagName, "Period", "childNodes");
  assertEquals(
    period.getElementsByTagName("AdaptationSet").length,
    2,
    "by tag",
  );
  const base = period.getElementsByTagName("BaseURL")[0];
  assertEquals(base.textContent, "a/", "textContent");
  assertEquals(base.childNodes[0].nodeValue, "a/", "nodeValue");
});
