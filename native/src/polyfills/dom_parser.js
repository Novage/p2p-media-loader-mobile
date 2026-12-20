// DOMParser (specs/engine.md, "Globals"): the part that the core's DASH
// parser (mpd-parser) uses, parseFromString. The core reads window.DOMParser
// once, when it loads, and makes one parser for each MPD. This one gives the
// work to xmldom, which the library embeds as published
// (natives.commonJs, native/src/modules.c). xmldom loads at the first parse:
// an engine that plays only HLS never compiles it.
(natives) => {
  const { commonJs, expose } = natives;
  // Kept now, so that a script that replaces these globals changes nothing
  // here.
  const { Map } = globalThis;

  // xmldom's files, each run once, as Node's require: "./dom" is dom.js. A
  // file that fails is not kept, as in Node.
  const modules = new Map();
  const require = (path) => {
    const name = `${path.replace(/^\.\//, "")}.js`;
    let module = modules.get(name);
    if (module === undefined) {
      module = { exports: {} };
      modules.set(name, module);
      try {
        commonJs(name)(module.exports, require, module);
      } catch (error) {
        modules.delete(name);
        throw error;
      }
    }
    return module.exports;
  };

  // xmldom's DOMParser, after the first parse.
  let XmlDomParser;

  class DOMParser {
    parseFromString(string, type) {
      XmlDomParser ??= require("./dom-parser").DOMParser;
      return new XmlDomParser().parseFromString(string, type);
    }
  }

  expose(DOMParser);
};
