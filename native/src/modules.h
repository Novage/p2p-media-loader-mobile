// The code that JS can load: the ES module of the web core's bundle, and the
// CommonJS files of xmldom, built into the library (CMakeLists.txt, embed_js).
// See specs/engine.md, "Modules".

#ifndef P2PML_MODULES_H
#define P2PML_MODULES_H

#include <stdbool.h>

#include "quickjs.h"

// Lets JS in `runtime` import the built-in modules by name.
void p2pml_add_modules(JSRuntime *runtime);

// Adds natives.commonJs to `natives`, which stays the caller's. False with an
// exception when it fails.
bool p2pml_add_common_js(JSContext *context, JSValueConst natives);

#endif
