#include "modules.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "polyfills.h"

// The core's bundle, p2p-media-loader-core.es.js (HLS and DASH), and xmldom's
// files, from the npm packages that native/package-lock.json pins.
// CMakeLists.txt (embed_js) generates them.
extern const p2pml_script p2pml_core_bundle[];
extern const p2pml_script p2pml_xmldom[];
extern const int p2pml_xmldom_count;

#define CORE_MODULE "p2p-media-loader-core"

// Node's wrapper of a CommonJS file. The start has no line break, so that the
// lines of the wrapped file keep their numbers.
static const char common_js_start[] = "(function (exports, require, module) {";
static const char common_js_end[] = "\n})";

// Compiles the module `name`; QuickJS evaluates it, and keeps it for the
// imports after the first. NULL with an exception for a name it does not know.
static JSModuleDef *load_module(JSContext *context, const char *name, void *opaque) {
  (void)opaque;
  if (strcmp(name, CORE_MODULE) != 0) {
    JS_ThrowReferenceError(context, "could not load module '%s'", name);
    return NULL;
  }
  const char *source = (const char *)p2pml_core_bundle[0].source;
  // The module's name is its file name: QuickJS finds a loaded module by it.
  JSValue module = JS_Eval(context, source, strlen(source), CORE_MODULE,
                           JS_EVAL_TYPE_MODULE | JS_EVAL_FLAG_COMPILE_ONLY);
  if (JS_IsException(module)) {
    return NULL;
  }
  // The context's list of loaded modules holds a reference of its own.
  JSModuleDef *loaded = JS_VALUE_GET_PTR(module);
  JS_FreeValue(context, module);
  return loaded;
}

void p2pml_add_modules(JSRuntime *runtime) {
  JS_SetModuleLoaderFunc(runtime, NULL, load_module, NULL);
}

// natives.commonJs(name): the CommonJS file `name` (an embedded file of
// xmldom, such as "dom.js") as Node wraps it, a function (exports, require,
// module), compiled with its file name, so that stack traces name the file and
// its lines. A ReferenceError for a name it does not know.
static JSValue common_js(JSContext *context, JSValueConst this_value, int argc,
                         JSValueConst *argv) {
  (void)this_value;
  (void)argc;
  const char *name = JS_ToCString(context, argv[0]);
  if (name == NULL) {
    return JS_EXCEPTION;
  }
  const p2pml_script *script = NULL;
  for (int i = 0; script == NULL && i < p2pml_xmldom_count; i++) {
    if (strcmp(p2pml_xmldom[i].name, name) == 0) {
      script = &p2pml_xmldom[i];
    }
  }
  if (script == NULL) {
    JS_ThrowReferenceError(context, "no CommonJS file '%s'", name);
    JS_FreeCString(context, name);
    return JS_EXCEPTION;
  }
  JS_FreeCString(context, name);
  const char *source = (const char *)script->source;
  size_t length = strlen(common_js_start) + strlen(source) + strlen(common_js_end);
  // With a NUL after it, as JS_Eval needs.
  char *wrapped = malloc(length + 1);
  if (wrapped == NULL) {
    return JS_ThrowOutOfMemory(context);
  }
  snprintf(wrapped, length + 1, "%s%s%s", common_js_start, source, common_js_end);
  JSValue function = JS_Eval(context, wrapped, length, script->name, JS_EVAL_TYPE_GLOBAL);
  free(wrapped);
  return function;
}

static const JSCFunctionListEntry common_js_functions[] = {
    JS_CFUNC_DEF("commonJs", 1, common_js),
};

bool p2pml_add_common_js(JSContext *context, JSValueConst natives) {
  return JS_SetPropertyFunctionList(
             context, natives, common_js_functions,
             (int)(sizeof common_js_functions / sizeof common_js_functions[0])) == 0;
}
