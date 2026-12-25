// Tests of engine.c, run by ctest with AddressSanitizer and
// UndefinedBehaviorSanitizer. QuickJS's asserts are on, so freeing the runtime
// checks that no JS object leaked.

#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "engine.h"
#include "http.h"
#include "modules.h"
#include "player.h"
#include "polyfills.h"
#include "websocket.h"

// test/js/*_test.js, which CMakeLists.txt builds in, and the setup scripts
// that run before each: harness.js, then the test data.
extern const p2pml_script p2pml_test_setup[];
extern const int p2pml_test_setup_count;
extern const p2pml_script p2pml_test_scripts[];
extern const int p2pml_test_scripts_count;

#define CHECK(condition)                                                                           \
  do {                                                                                             \
    if (!(condition)) {                                                                            \
      fprintf(stderr, "%s:%d: check failed: %s\n", __FILE__, __LINE__, #condition);                \
      abort();                                                                                     \
    }                                                                                              \
  } while (0)

// navigator.userAgent of the test engines.
#define USER_AGENT "test-agent"

// The lines that an engine wrote. The engine thread writes them; the test
// reads them after the thread ended.
enum { MAX_LINES = 32 };

typedef struct {
  int count;
  p2pml_log_level levels[MAX_LINES];
  char *lines[MAX_LINES];
} captured_log;

static void capture(void *data, p2pml_log_level level, const char *message) {
  captured_log *log = data;
  CHECK(log->count < MAX_LINES);
  log->levels[log->count] = level;
  log->lines[log->count] = strdup(message);
  CHECK(log->lines[log->count] != NULL);
  log->count++;
}

// The log of a test that expects no line: no console call, and no uncaught
// error, also none caused by a close.
static void no_line_expected(void *data, p2pml_log_level level, const char *message) {
  (void)data;
  fprintf(stderr, "unexpected line (level %d): %s\n", (int)level, message);
  abort();
}

static void free_log(captured_log *log) {
  for (int i = 0; i < log->count; i++) {
    free(log->lines[i]);
  }
}

typedef struct {
  p2pml_engine *engine;
  captured_log *log;
} run_args;

// The fake HTTP client of every test engine (see add_test_globals): it
// records each start in fakeHttp.started and each cancel in
// fakeHttp.cancelled, and counts the cancels here.
static atomic_int fake_cancels;

// Calls <fake>[array].push(value) on the global `fake`; `value` is taken.
// Does nothing before add_test_globals.
static void push_to(JSContext *context, const char *name, const char *array, JSValue value) {
  JSValue global = JS_GetGlobalObject(context);
  JSValue fake = JS_GetPropertyStr(context, global, name);
  // Without the fake, a get from undefined would leave a TypeError pending.
  JSValue list = JS_IsObject(fake) ? JS_GetPropertyStr(context, fake, array) : JS_UNDEFINED;
  if (JS_IsArray(context, list)) {
    JSValue length = JS_GetPropertyStr(context, list, "length");
    uint32_t count = 0;
    CHECK(JS_ToUint32(context, &count, length) == 0);
    JS_FreeValue(context, length);
    CHECK(JS_SetPropertyUint32(context, list, count, value) >= 0);
  } else {
    JS_FreeValue(context, value);
  }
  JS_FreeValue(context, list);
  JS_FreeValue(context, fake);
  JS_FreeValue(context, global);
}

// The fake WebSocket client of every test engine: fakeWs.opened, sent,
// closed and cancelled record its calls; the cancels are counted here.
static atomic_int fake_ws_cancels;

// A new Uint8Array of a copy of `bytes`.
static JSValue bytes_value(JSContext *context, const uint8_t *bytes, size_t length) {
  JSValue buffer = JS_NewArrayBufferCopy(context, bytes, length);
  JSValueConst typed[] = {buffer, JS_UNDEFINED, JS_UNDEFINED};
  JSValue array = JS_NewTypedArray(context, 3, typed, JS_TYPED_ARRAY_UINT8);
  JS_FreeValue(context, buffer);
  return array;
}

static void fake_ws_open(void *data, int32_t id, const char *url, size_t protocol_count,
                         const char *const *protocols) {
  JSContext *context = p2pml_engine_context(data);
  JSValue socket = JS_NewObject(context);
  JSValue list = JS_NewArray(context);
  for (size_t i = 0; i < protocol_count; i++) {
    CHECK(JS_SetPropertyUint32(context, list, (uint32_t)i, JS_NewString(context, protocols[i])) >=
          0);
  }
  CHECK(JS_SetPropertyStr(context, socket, "id", JS_NewInt32(context, id)) >= 0);
  CHECK(JS_SetPropertyStr(context, socket, "url", JS_NewString(context, url)) >= 0);
  CHECK(JS_SetPropertyStr(context, socket, "protocols", list) >= 0);
  push_to(context, "fakeWs", "opened", socket);
}

static void fake_ws_send(void *data, int32_t id, bool binary, const uint8_t *bytes, size_t length) {
  JSContext *context = p2pml_engine_context(data);
  JSValue sent = JS_NewObject(context);
  CHECK(JS_SetPropertyStr(context, sent, "id", JS_NewInt32(context, id)) >= 0);
  CHECK(JS_SetPropertyStr(context, sent, "data",
                          binary ? bytes_value(context, bytes, length)
                                 : JS_NewStringLen(context, (const char *)bytes, length)) >= 0);
  push_to(context, "fakeWs", "sent", sent);
}

static void fake_ws_close(void *data, int32_t id, int code, const uint8_t *reason,
                          size_t reason_length) {
  JSContext *context = p2pml_engine_context(data);
  JSValue closed = JS_NewObject(context);
  CHECK(JS_SetPropertyStr(context, closed, "id", JS_NewInt32(context, id)) >= 0);
  CHECK(JS_SetPropertyStr(context, closed, "code", JS_NewInt32(context, code)) >= 0);
  CHECK(JS_SetPropertyStr(context, closed, "reason",
                          JS_NewStringLen(context, (const char *)reason, reason_length)) >= 0);
  push_to(context, "fakeWs", "closed", closed);
}

static void fake_ws_cancel(void *data, int32_t id) {
  atomic_fetch_add(&fake_ws_cancels, 1);
  push_to(p2pml_engine_context(data), "fakeWs", "cancelled",
          JS_NewInt32(p2pml_engine_context(data), id));
}

// The fake player client of every test engine: fakePlayer.answers records
// each answer to a call as {id, kind}: "value" with `value` (the JSON text),
// "segment" with `data` (a Uint8Array), `bandwidth` and `main`, "fail" with `type` and
// `message`. new_answer makes the {id, kind} object; its caller sets the other
// members and pushes it.
static JSValue new_answer(JSContext *context, int32_t id, const char *kind) {
  JSValue answer = JS_NewObject(context);
  CHECK(JS_SetPropertyStr(context, answer, "id", JS_NewInt32(context, id)) >= 0);
  CHECK(JS_SetPropertyStr(context, answer, "kind", JS_NewString(context, kind)) >= 0);
  return answer;
}

static void fake_player_value(void *data, int32_t id, const uint8_t *json, size_t length) {
  JSContext *context = p2pml_engine_context(data);
  JSValue answer = new_answer(context, id, "value");
  CHECK(JS_SetPropertyStr(context, answer, "value",
                          JS_NewStringLen(context, (const char *)json, length)) >= 0);
  push_to(context, "fakePlayer", "answers", answer);
}

static void fake_player_segment(void *data, int32_t id, const uint8_t *bytes, size_t length,
                                double bandwidth, bool main) {
  JSContext *context = p2pml_engine_context(data);
  JSValue answer = new_answer(context, id, "segment");
  CHECK(JS_SetPropertyStr(context, answer, "data", bytes_value(context, bytes, length)) >= 0);
  CHECK(JS_SetPropertyStr(context, answer, "bandwidth", JS_NewFloat64(context, bandwidth)) >= 0);
  CHECK(JS_SetPropertyStr(context, answer, "main", JS_NewBool(context, main)) >= 0);
  push_to(context, "fakePlayer", "answers", answer);
}

static void fake_player_fail(void *data, int32_t id, const uint8_t *type, size_t type_length,
                             const uint8_t *message, size_t message_length) {
  JSContext *context = p2pml_engine_context(data);
  JSValue answer = new_answer(context, id, "fail");
  CHECK(JS_SetPropertyStr(context, answer, "type",
                          JS_NewStringLen(context, (const char *)type, type_length)) >= 0);
  CHECK(JS_SetPropertyStr(context, answer, "message",
                          JS_NewStringLen(context, (const char *)message, message_length)) >= 0);
  push_to(context, "fakePlayer", "answers", answer);
}

// fakePlayer.coreEvents records each of the core's events as {name, json}, as
// fake_player_value records a value.
static void fake_player_core_event(void *data, const uint8_t *name, size_t name_length,
                                   const uint8_t *json, size_t json_length) {
  JSContext *context = p2pml_engine_context(data);
  JSValue event = JS_NewObject(context);
  CHECK(JS_SetPropertyStr(context, event, "name",
                          JS_NewStringLen(context, (const char *)name, name_length)) >= 0);
  CHECK(JS_SetPropertyStr(context, event, "json",
                          JS_NewStringLen(context, (const char *)json, json_length)) >= 0);
  push_to(context, "fakePlayer", "coreEvents", event);
}

// The platform's functions: fakePlayer.onCall(function, json) gives the
// answer as JSON text, or undefined for none.
static void fake_player_call(void *data, int32_t function, const uint8_t *json, size_t length,
                             void (*answer)(void *answer_data, const uint8_t *json, size_t length),
                             void *answer_data) {
  JSContext *context = p2pml_engine_context(data);
  JSValue global = JS_GetGlobalObject(context);
  JSValue player = JS_GetPropertyStr(context, global, "fakePlayer");
  JSValue on_call = JS_GetPropertyStr(context, player, "onCall");
  JSValue args[2] = {JS_NewInt32(context, function),
                     JS_NewStringLen(context, (const char *)json, length)};
  JSValue result = JS_Call(context, on_call, player, 2, args);
  CHECK(!JS_IsException(result));
  if (JS_IsString(result)) {
    size_t answer_length = 0;
    const char *text = JS_ToCStringLen(context, &answer_length, result);
    CHECK(text != NULL);
    answer(answer_data, (const uint8_t *)text, answer_length);
    JS_FreeCString(context, text);
  }
  JS_FreeValue(context, result);
  JS_FreeValue(context, args[1]);
  JS_FreeValue(context, on_call);
  JS_FreeValue(context, player);
  JS_FreeValue(context, global);
}

// The platform's async functions: fakePlayer.onCallAsync(function, id, json,
// bytes) gets each call, with its bytes as a Uint8Array or undefined; the test
// answers it with fakePlayer.send("answer", id, json).
static void fake_player_call_async(void *data, int32_t function, int32_t id, const uint8_t *json,
                                   size_t length, const uint8_t *bytes, size_t bytes_length) {
  JSContext *context = p2pml_engine_context(data);
  JSValue global = JS_GetGlobalObject(context);
  JSValue player = JS_GetPropertyStr(context, global, "fakePlayer");
  JSValue on_call = JS_GetPropertyStr(context, player, "onCallAsync");
  JSValue args[4] = {JS_NewInt32(context, function), JS_NewInt32(context, id),
                     JS_NewStringLen(context, (const char *)json, length),
                     bytes != NULL ? bytes_value(context, bytes, bytes_length) : JS_UNDEFINED};
  JSValue result = JS_Call(context, on_call, player, 4, args);
  CHECK(!JS_IsException(result));
  JS_FreeValue(context, result);
  JS_FreeValue(context, args[3]);
  JS_FreeValue(context, args[2]);
  JS_FreeValue(context, on_call);
  JS_FreeValue(context, player);
  JS_FreeValue(context, global);
}

static void fake_start(void *data, int32_t id, const char *method, const char *url,
                       size_t header_count, const char *const *headers) {
  JSContext *context = p2pml_engine_context(data);
  JSValue request = JS_NewObject(context);
  JSValue names = JS_NewObject(context);
  for (size_t i = 0; i < header_count; i++) {
    CHECK(JS_SetPropertyStr(context, names, headers[2 * i],
                            JS_NewString(context, headers[2 * i + 1])) >= 0);
  }
  CHECK(JS_SetPropertyStr(context, request, "id", JS_NewInt32(context, id)) >= 0);
  CHECK(JS_SetPropertyStr(context, request, "method", JS_NewString(context, method)) >= 0);
  CHECK(JS_SetPropertyStr(context, request, "url", JS_NewString(context, url)) >= 0);
  CHECK(JS_SetPropertyStr(context, request, "headers", names) >= 0);
  push_to(context, "fakeHttp", "started", request);
}

static void fake_cancel(void *data, int32_t id) {
  atomic_fetch_add(&fake_cancels, 1);
  push_to(p2pml_engine_context(data), "fakeHttp", "cancelled",
          JS_NewInt32(p2pml_engine_context(data), id));
}

static void *run_engine(void *data) {
  run_args *args = data;
  p2pml_http_client fake = {.start = fake_start, .cancel = fake_cancel, .data = args->engine};
  p2pml_ws_client fake_ws = {.open = fake_ws_open,
                             .send = fake_ws_send,
                             .close = fake_ws_close,
                             .cancel = fake_ws_cancel,
                             .data = args->engine};
  p2pml_player_client fake_player = {.value = fake_player_value,
                                     .segment = fake_player_segment,
                                     .fail = fake_player_fail,
                                     .core_event = fake_player_core_event,
                                     .call = fake_player_call,
                                     .call_async = fake_player_call_async,
                                     .data = args->engine};
  CHECK(p2pml_engine_run(args->engine, args->log != NULL ? capture : no_line_expected, args->log,
                         &fake, &fake_ws, &fake_player));
  free(args);
  return NULL;
}

// Runs the engine on a new thread; its lines go to `log`, which can be NULL
// when the test expects none.
static pthread_t start_with_log(p2pml_engine *engine, captured_log *log) {
  run_args *args = malloc(sizeof *args);
  CHECK(args != NULL);
  *args = (run_args){.engine = engine, .log = log};
  // As the Android engine thread (JsEngine.kt): QuickJS stops JS at 1 MiB of
  // stack, more than a default pthread has on macOS.
  pthread_attr_t attributes;
  CHECK(pthread_attr_init(&attributes) == 0);
  CHECK(pthread_attr_setstacksize(&attributes, (size_t)2 * 1024 * 1024) == 0);
  pthread_t thread;
  CHECK(pthread_create(&thread, &attributes, run_engine, args) == 0);
  pthread_attr_destroy(&attributes);
  return thread;
}

static pthread_t start(p2pml_engine *engine) { return start_with_log(engine, NULL); }

static void stop(p2pml_engine *engine, pthread_t thread) {
  CHECK(pthread_join(thread, NULL) == 0);
  p2pml_engine_free(engine);
}

static void close_engine(p2pml_engine *engine, void *data) {
  (void)data;
  p2pml_engine_close(engine);
}

static void no_discard(void *data) { (void)data; }

static void post_close(p2pml_engine *engine) {
  CHECK(p2pml_engine_post(engine, close_engine, no_discard, NULL));
}

// A task that records its number in a log.
typedef struct {
  int entries[64];
  int count;
  int discarded;
} task_log;

typedef struct {
  task_log *log;
  int number;
} log_task;

static void record(p2pml_engine *engine, void *data) {
  (void)engine;
  log_task *task = data;
  task->log->entries[task->log->count++] = task->number;
  free(task);
}

static void discard_record(void *data) {
  log_task *task = data;
  task->log->discarded++;
  free(task);
}

static bool post_record(p2pml_engine *engine, task_log *log, int number) {
  log_task *task = malloc(sizeof *task);
  CHECK(task != NULL);
  *task = (log_task){.log = log, .number = number};
  bool posted = p2pml_engine_post(engine, record, discard_record, task);
  if (!posted) {
    free(task);
  }
  return posted;
}

// A task that evaluates a script and keeps the result.
typedef struct {
  const char *code;
  bool ok;
  p2pml_eval_result result;
} eval_task;

static void evaluate(p2pml_engine *engine, void *data) {
  eval_task *task = data;
  task->ok = p2pml_engine_eval(engine, task->code, strlen(task->code), "test.js", &task->result);
}

static void post_eval(p2pml_engine *engine, eval_task *task) {
  CHECK(p2pml_engine_post(engine, evaluate, no_discard, task));
}

static void test_close_without_tasks(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  CHECK(engine != NULL);
  pthread_t thread = start(engine);
  p2pml_engine_close(engine);
  p2pml_engine_close(engine);
  stop(engine, thread);
}

static void test_tasks_run_in_order(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  task_log log = {0};
  for (int i = 0; i < 32; i++) {
    CHECK(post_record(engine, &log, i));
  }
  post_close(engine);
  stop(engine, start(engine));
  CHECK(log.count == 32);
  for (int i = 0; i < 32; i++) {
    CHECK(log.entries[i] == i);
  }
  CHECK(log.discarded == 0);
}

enum { POSTERS = 4, POSTS = 2000 };

typedef struct {
  p2pml_engine *engine;
  atomic_int *runs;
} poster_args;

static void count_run(p2pml_engine *engine, void *data) {
  (void)engine;
  atomic_fetch_add((atomic_int *)data, 1);
}

static void *post_many(void *data) {
  poster_args *args = data;
  for (int i = 0; i < POSTS; i++) {
    CHECK(p2pml_engine_post(args->engine, count_run, no_discard, &args->runs[i]));
  }
  return NULL;
}

static void test_tasks_from_many_threads_run_once(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  pthread_t thread = start(engine);
  static atomic_int runs[POSTERS][POSTS];
  pthread_t posters[POSTERS];
  poster_args arguments[POSTERS];
  for (int i = 0; i < POSTERS; i++) {
    arguments[i] = (poster_args){.engine = engine, .runs = runs[i]};
    CHECK(pthread_create(&posters[i], NULL, post_many, &arguments[i]) == 0);
  }
  for (int i = 0; i < POSTERS; i++) {
    CHECK(pthread_join(posters[i], NULL) == 0);
  }
  post_close(engine);
  stop(engine, thread);
  for (int i = 0; i < POSTERS; i++) {
    for (int j = 0; j < POSTS; j++) {
      CHECK(atomic_load(&runs[i][j]) == 1);
    }
  }
}

static void test_promise_jobs_run_before_the_next_task(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  eval_task first = {.code = "globalThis.steps = [];"
                             "Promise.resolve().then(() => steps.push('job'));"
                             "steps.push('task');"};
  eval_task second = {.code = "steps.push('next task'); steps.join()"};
  post_eval(engine, &first);
  post_eval(engine, &second);
  post_close(engine);
  stop(engine, start(engine));
  CHECK(first.ok && second.ok);
  CHECK(strcmp(second.result.value, "task,job,next task") == 0);
  p2pml_eval_result_free(&first.result);
  p2pml_eval_result_free(&second.result);
}

static void test_close_from_a_task_discards_the_rest(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  task_log log = {0};
  CHECK(post_record(engine, &log, 1));
  post_close(engine);
  CHECK(post_record(engine, &log, 2));
  CHECK(post_record(engine, &log, 3));
  stop(engine, start(engine));
  CHECK(log.count == 1 && log.entries[0] == 1);
  CHECK(log.discarded == 2);
}

static void test_close_before_run_discards_all(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  task_log log = {0};
  CHECK(post_record(engine, &log, 1));
  p2pml_engine_close(engine);
  CHECK(!post_record(engine, &log, 2));
  stop(engine, start(engine));
  CHECK(log.count == 0 && log.discarded == 1);
}

static void test_free_without_run_discards_all(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  task_log log = {0};
  CHECK(post_record(engine, &log, 1));
  p2pml_engine_free(engine);
  CHECK(log.count == 0 && log.discarded == 1);
}

static atomic_bool marked;

// Returns a new undefined value for the caller to free; the arguments stay
// QuickJS's.
static JSValue mark(JSContext *context, JSValueConst this_value, int argc, JSValueConst *argv) {
  (void)context;
  (void)this_value;
  (void)argc;
  (void)argv;
  atomic_store(&marked, true);
  return JS_UNDEFINED;
}

static p2pml_engine *engine_to_close;

// Closes `engine_to_close`. Returns a new undefined value, as mark().
static JSValue close_from_js(JSContext *context, JSValueConst this_value, int argc,
                             JSValueConst *argv) {
  (void)context;
  (void)this_value;
  (void)argc;
  (void)argv;
  p2pml_engine_close(engine_to_close);
  return JS_UNDEFINED;
}

// Runs QuickJS's garbage collector, as std.gc() of quickjs-libc does. Returns
// a new undefined value, as mark().
static JSValue run_gc(JSContext *context, JSValueConst this_value, int argc, JSValueConst *argv) {
  (void)this_value;
  (void)argc;
  (void)argv;
  JS_RunGC(JS_GetRuntime(context));
  return JS_UNDEFINED;
}

// The bytes of Uint8Array `value`, valid while it lives.
static const uint8_t *typed_array_bytes(JSContext *context, JSValueConst value, size_t *length) {
  size_t offset = 0;
  size_t size = 0;
  JSValue buffer = JS_GetTypedArrayBuffer(context, value, &offset, length, NULL);
  CHECK(!JS_IsException(buffer));
  const uint8_t *bytes = JS_GetArrayBuffer(context, &size, buffer);
  JS_FreeValue(context, buffer);
  return bytes + offset;
}

// The fake client's events, from JS, through the platform's functions:
// fakeHttp.respond(id, status, statusText, url, [name, value, ...]),
// fakeHttp.data(id, Uint8Array), fakeHttp.end(id) and fakeHttp.fail(id,
// message). Each posts a task, as from a platform's thread, and returns
// whether the engine took it. Values as mark().
static JSValue fake_event(JSContext *context, JSValueConst this_value, int argc, JSValueConst *argv,
                          int kind) {
  (void)this_value;
  (void)argc;
  p2pml_engine *engine = JS_GetContextOpaque(context);
  int32_t id = 0;
  CHECK(JS_ToInt32(context, &id, argv[0]) == 0);
  bool posted = false;
  if (kind == 0) {
    int32_t status = 0;
    CHECK(JS_ToInt32(context, &status, argv[1]) == 0);
    const char *text = JS_ToCString(context, argv[2]);
    const char *url = JS_ToCString(context, argv[3]);
    JSValue length = JS_GetPropertyStr(context, argv[4], "length");
    uint32_t count = 0;
    CHECK(text != NULL && url != NULL && JS_ToUint32(context, &count, length) == 0);
    JS_FreeValue(context, length);
    const char *headers[32];
    CHECK(count <= 32);
    for (uint32_t i = 0; i < count; i++) {
      JSValue header = JS_GetPropertyUint32(context, argv[4], i);
      headers[i] = JS_ToCString(context, header);
      JS_FreeValue(context, header);
    }
    posted = p2pml_http_response(engine, id, status, text, url, count / 2, headers);
    for (uint32_t i = 0; i < count; i++) {
      JS_FreeCString(context, headers[i]);
    }
    JS_FreeCString(context, url);
    JS_FreeCString(context, text);
  } else if (kind == 1) {
    size_t length = 0;
    const uint8_t *bytes = typed_array_bytes(context, argv[1], &length);
    posted = p2pml_http_data(engine, id, bytes, length);
  } else if (kind == 2) {
    posted = p2pml_http_end(engine, id);
  } else {
    const char *message = JS_ToCString(context, argv[1]);
    CHECK(message != NULL);
    posted = p2pml_http_fail(engine, id, message);
    JS_FreeCString(context, message);
  }
  return JS_NewBool(context, posted);
}

// The fake WebSocket client's events, from JS, as the HTTP ones:
// fakeWs.open(id, protocol, extensions), fakeWs.message(id, data) with a
// string (text) or a Uint8Array (binary), and fakeWs.close(id, code, reason,
// wasClean, failed).
static JSValue fake_ws_event(JSContext *context, JSValueConst this_value, int argc,
                             JSValueConst *argv, int kind) {
  (void)this_value;
  (void)argc;
  p2pml_engine *engine = JS_GetContextOpaque(context);
  int32_t id = 0;
  CHECK(JS_ToInt32(context, &id, argv[0]) == 0);
  bool posted = false;
  if (kind == 0) {
    const char *protocol = JS_ToCString(context, argv[1]);
    const char *extensions = JS_ToCString(context, argv[2]);
    CHECK(protocol != NULL && extensions != NULL);
    posted = p2pml_ws_open(engine, id, protocol, extensions);
    JS_FreeCString(context, extensions);
    JS_FreeCString(context, protocol);
  } else if (kind == 1 && JS_IsString(argv[1])) {
    size_t length = 0;
    const char *text = JS_ToCStringLen(context, &length, argv[1]);
    CHECK(text != NULL);
    posted = p2pml_ws_message(engine, id, false, (const uint8_t *)text, length);
    JS_FreeCString(context, text);
  } else if (kind == 1) {
    size_t length = 0;
    const uint8_t *bytes = typed_array_bytes(context, argv[1], &length);
    posted = p2pml_ws_message(engine, id, true, bytes, length);
  } else {
    int32_t code = 0;
    CHECK(JS_ToInt32(context, &code, argv[1]) == 0);
    size_t length = 0;
    const char *reason = JS_ToCStringLen(context, &length, argv[2]);
    CHECK(reason != NULL);
    posted = p2pml_ws_close(engine, id, code, (const uint8_t *)reason, length,
                            JS_ToBool(context, argv[3]), JS_ToBool(context, argv[4]));
    JS_FreeCString(context, reason);
  }
  return JS_NewBool(context, posted);
}

// An event of the fake player, copied for its task.
typedef struct {
  char *name;
  int32_t id;
  size_t count;
  // Strings that the event owns, or undefined.
  p2pml_arg texts[P2PML_CHANNEL_MAX_ARGS];
} player_event;

static void free_player_event(void *data) {
  player_event *event = data;
  free(event->name);
  for (size_t i = 0; i < event->count; i++) {
    free((void *)event->texts[i].pointer);
  }
  free(event);
}

// The task of an event: gives it to the bridge, as the platform's task does;
// one that JS did not take is recorded as an answer {id, kind: "notTaken"}.
static void run_player_event(p2pml_engine *engine, void *data) {
  player_event *event = data;
  if (!p2pml_player_event(engine, event->name, event->id, event->count, event->texts)) {
    JSContext *context = p2pml_engine_context(engine);
    push_to(context, "fakePlayer", "answers", new_answer(context, event->id, "notTaken"));
  }
  free_player_event(event);
}

// fakePlayer.send(name, id, ...texts): posts a player event as a task, as the
// platform does from its threads; a text is a string, a Uint8Array (bytes, as
// the platform's data argument) or undefined.
static JSValue fake_player_send(JSContext *context, JSValueConst this_value, int argc,
                                JSValueConst *argv) {
  (void)this_value;
  CHECK(argc >= 2 && argc - 2 <= P2PML_CHANNEL_MAX_ARGS);
  player_event *event = calloc(1, sizeof *event);
  CHECK(event != NULL);
  const char *name = JS_ToCString(context, argv[0]);
  CHECK(name != NULL && JS_ToInt32(context, &event->id, argv[1]) == 0);
  event->name = strdup(name);
  JS_FreeCString(context, name);
  event->count = (size_t)argc - 2;
  for (size_t i = 0; i < event->count; i++) {
    event->texts[i] = (p2pml_arg){.type = P2PML_ARG_UNDEFINED};
    if (JS_IsUndefined(argv[2 + i])) {
      continue;
    }
    if (!JS_IsString(argv[2 + i])) {
      size_t size = 0;
      const uint8_t *bytes = typed_array_bytes(context, argv[2 + i], &size);
      // One byte more, so that no copy is of length 0.
      uint8_t *copy = malloc(size + 1);
      CHECK(copy != NULL);
      memcpy(copy, bytes, size);
      event->texts[i] = (p2pml_arg){.type = P2PML_ARG_BYTES, .pointer = copy, .length = size};
      continue;
    }
    size_t length = 0;
    const char *text = JS_ToCStringLen(context, &length, argv[2 + i]);
    CHECK(text != NULL);
    char *copy = malloc(length + 1);
    CHECK(copy != NULL);
    memcpy(copy, text, length + 1);
    JS_FreeCString(context, text);
    event->texts[i] = (p2pml_arg){.type = P2PML_ARG_STRING, .pointer = copy, .length = length};
  }
  CHECK(
      p2pml_engine_post(JS_GetContextOpaque(context), run_player_event, free_player_event, event));
  return JS_UNDEFINED;
}

static const JSCFunctionListEntry fake_ws_functions[] = {
    JS_CFUNC_MAGIC_DEF("open", 3, fake_ws_event, 0),
    JS_CFUNC_MAGIC_DEF("message", 2, fake_ws_event, 1),
    JS_CFUNC_MAGIC_DEF("close", 5, fake_ws_event, 2),
};

static const JSCFunctionListEntry fake_http_functions[] = {
    JS_CFUNC_MAGIC_DEF("respond", 5, fake_event, 0),
    JS_CFUNC_MAGIC_DEF("data", 2, fake_event, 1),
    JS_CFUNC_MAGIC_DEF("end", 1, fake_event, 2),
    JS_CFUNC_MAGIC_DEF("fail", 2, fake_event, 3),
};

// Gives the script a global mark() that sets `marked`, closeEngine(),
// runGc(), and fakeHttp, fakeWs and fakePlayer, the fake clients' records and
// events.
static void add_test_globals(p2pml_engine *engine, void *data) {
  (void)data;
  engine_to_close = engine;
  JSContext *context = p2pml_engine_context(engine);
  JSValue global = JS_GetGlobalObject(context);
  JS_SetPropertyStr(context, global, "mark", JS_NewCFunction(context, mark, "mark", 0));
  JS_SetPropertyStr(context, global, "closeEngine",
                    JS_NewCFunction(context, close_from_js, "closeEngine", 0));
  JS_SetPropertyStr(context, global, "runGc", JS_NewCFunction(context, run_gc, "runGc", 0));
  JSValue fake = JS_NewObject(context);
  JS_SetPropertyFunctionList(context, fake, fake_http_functions,
                             (int)(sizeof fake_http_functions / sizeof fake_http_functions[0]));
  JS_SetPropertyStr(context, fake, "started", JS_NewArray(context));
  JS_SetPropertyStr(context, fake, "cancelled", JS_NewArray(context));
  JS_SetPropertyStr(context, global, "fakeHttp", fake);
  JSValue fake_ws = JS_NewObject(context);
  JS_SetPropertyFunctionList(context, fake_ws, fake_ws_functions,
                             (int)(sizeof fake_ws_functions / sizeof fake_ws_functions[0]));
  JS_SetPropertyStr(context, fake_ws, "opened", JS_NewArray(context));
  JS_SetPropertyStr(context, fake_ws, "sent", JS_NewArray(context));
  JS_SetPropertyStr(context, fake_ws, "closed", JS_NewArray(context));
  JS_SetPropertyStr(context, fake_ws, "cancelled", JS_NewArray(context));
  JS_SetPropertyStr(context, global, "fakeWs", fake_ws);
  JSValue fake_player = JS_NewObject(context);
  JS_SetPropertyStr(context, fake_player, "send",
                    JS_NewCFunction(context, fake_player_send, "send", 2));
  JS_SetPropertyStr(context, fake_player, "answers", JS_NewArray(context));
  JS_SetPropertyStr(context, fake_player, "coreEvents", JS_NewArray(context));
  JS_SetPropertyStr(context, global, "fakePlayer", fake_player);
  // The polyfills' natives.commonJs, to test it.
  CHECK(p2pml_add_common_js(context, global));
  JS_FreeValue(context, global);
}

static void eval_and_close(p2pml_engine *engine, void *data) {
  evaluate(engine, data);
  p2pml_engine_close(engine);
}

static void test_no_promise_job_runs_after_close(void) {
  atomic_store(&marked, false);
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  CHECK(p2pml_engine_post(engine, add_test_globals, no_discard, NULL));
  // Freeing the runtime frees the job that does not run.
  eval_task task = {.code = "Promise.resolve().then(mark); 'queued'"};
  CHECK(p2pml_engine_post(engine, eval_and_close, no_discard, &task));
  stop(engine, start(engine));
  CHECK(task.ok && strcmp(task.result.value, "queued") == 0);
  CHECK(!atomic_load(&marked));
  p2pml_eval_result_free(&task.result);
}

// Evaluates `code` in a new engine with the test globals, and closes the
// engine once the script calls mark(). Any line in the log fails the test.
static eval_task close_when_marked(const char *code) {
  atomic_store(&marked, false);
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  CHECK(p2pml_engine_post(engine, add_test_globals, no_discard, NULL));
  eval_task task = {.code = code};
  post_eval(engine, &task);
  pthread_t thread = start(engine);
  while (!atomic_load(&marked)) {
    sched_yield();
  }
  p2pml_engine_close(engine);
  stop(engine, thread);
  return task;
}

static void test_close_stops_running_js(void) {
  // The script cannot catch the error that stops it.
  eval_task task = close_when_marked("mark(); for (;;) { try { for (;;) {} } catch (e) {} }");
  CHECK(!task.ok && task.result.closed && task.result.error == NULL);
  p2pml_eval_result_free(&task.result);
}

static void close_and_eval(p2pml_engine *engine, void *data) {
  p2pml_engine_close(engine);
  evaluate(engine, data);
}

static void test_no_script_runs_after_close(void) {
  atomic_store(&marked, false);
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  CHECK(p2pml_engine_post(engine, add_test_globals, no_discard, NULL));
  eval_task task = {.code = "mark()"};
  CHECK(p2pml_engine_post(engine, close_and_eval, no_discard, &task));
  stop(engine, start(engine));
  CHECK(!task.ok && task.result.closed && task.result.error == NULL);
  CHECK(!atomic_load(&marked));
  p2pml_eval_result_free(&task.result);
}

static void test_a_script_that_closes_the_engine_fails(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  CHECK(p2pml_engine_post(engine, add_test_globals, no_discard, NULL));
  // The script completes, but its result comes after the close.
  eval_task task = {.code = "closeEngine(); 'done'"};
  post_eval(engine, &task);
  stop(engine, start(engine));
  CHECK(!task.ok && task.result.closed);
  CHECK(task.result.value == NULL && task.result.error == NULL && task.result.stack == NULL);
  p2pml_eval_result_free(&task.result);
}

// Evaluates one script in a new engine.
static eval_task eval_once(const char *code) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  eval_task task = {.code = code};
  post_eval(engine, &task);
  post_close(engine);
  stop(engine, start(engine));
  return task;
}

static void test_eval_gives_the_value(void) {
  eval_task task = eval_once("[1 + 1, typeof undefined, null].join(' ')");
  CHECK(task.ok);
  CHECK(strcmp(task.result.value, "2 undefined ") == 0);
  CHECK(task.result.error == NULL && task.result.stack == NULL);
  p2pml_eval_result_free(&task.result);
}

static void test_eval_gives_cesu8(void) {
  // U+1F600 as a surrogate pair, each half in three bytes: modified UTF-8.
  eval_task task = eval_once("'\\u{1F600}'");
  CHECK(task.ok);
  CHECK(strcmp(task.result.value, "\xED\xA0\xBD\xED\xB8\x80") == 0);
  p2pml_eval_result_free(&task.result);
}

static void test_eval_gives_the_exception_and_its_stack(void) {
  eval_task task = eval_once("function fail() { throw new TypeError('bad value'); }\nfail();");
  CHECK(!task.ok);
  CHECK(task.result.value == NULL);
  CHECK(strcmp(task.result.error, "TypeError: bad value") == 0);
  CHECK(task.result.stack != NULL);
  CHECK(strstr(task.result.stack, "at fail (test.js:1") != NULL);
  p2pml_eval_result_free(&task.result);
}

static void test_eval_of_a_thrown_primitive_has_no_stack(void) {
  eval_task task = eval_once("throw 42");
  CHECK(!task.ok);
  CHECK(strcmp(task.result.error, "42") == 0);
  CHECK(task.result.stack == NULL);
  p2pml_eval_result_free(&task.result);
}

static void test_eval_of_a_value_string_cannot_convert(void) {
  eval_task task = eval_once("({ toString() { throw new Error('no'); } })");
  CHECK(task.ok);
  CHECK(strcmp(task.result.value, "<a value that cannot be converted to a string>") == 0);
  p2pml_eval_result_free(&task.result);
}

// Runs `code` in a new engine with the test globals, until the script closes
// the engine, such as with setTimeout(closeEngine, 50). The script must not
// throw.
static void run_script(const char *code, captured_log *log) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  CHECK(engine != NULL);
  CHECK(p2pml_engine_post(engine, add_test_globals, no_discard, NULL));
  eval_task task = {.code = code};
  post_eval(engine, &task);
  stop(engine, start_with_log(engine, log));
  if (!task.ok && !task.result.closed) {
    fprintf(stderr, "the script threw: %s\n", task.result.error);
  }
  CHECK(task.ok || task.result.closed);
  p2pml_eval_result_free(&task.result);
}

// Checks line `index`, which the test checked is in the log: its level, and
// its text, or only the start of its text when `whole` is false.
static void check_line(const captured_log *log, int index, p2pml_log_level level, const char *text,
                       bool whole) {
  const char *line = log->lines[index];
  if (log->levels[index] != level ||
      (whole ? strcmp(line, text) : strncmp(line, text, strlen(text))) != 0) {
    fprintf(stderr, "line %d (level %d): %s\nexpected (level %d): %s\n", index,
            (int)log->levels[index], line, (int)level, text);
    abort();
  }
}

static void test_timers_run_by_deadline_then_by_call(void) {
  captured_log log = {0};
  run_script("setTimeout(() => console.log('c'), 20);"
             "setTimeout(() => console.log('a'), 0);"
             "setTimeout(() => console.log('b'), 0);"
             "setTimeout(() => console.log('d'), 20);"
             "setTimeout(closeEngine, 40);",
             &log);
  CHECK(log.count == 4);
  check_line(&log, 0, P2PML_LOG_INFO, "a", true);
  check_line(&log, 1, P2PML_LOG_INFO, "b", true);
  check_line(&log, 2, P2PML_LOG_INFO, "c", true);
  check_line(&log, 3, P2PML_LOG_INFO, "d", true);
  free_log(&log);
}

static void test_clear_timeout(void) {
  captured_log log = {0};
  // `second` is due in the same pass as `first`, which clears it.
  run_script("setTimeout(() => { console.log('first'); clearTimeout(second); }, 0);"
             "const second = setTimeout(() => console.log('second'), 0);"
             "clearTimeout(setTimeout(() => console.log('third'), 5));"
             "clearTimeout(123456); clearTimeout(); clearTimeout('x');"
             "setTimeout(closeEngine, 20);",
             &log);
  CHECK(log.count == 1);
  check_line(&log, 0, P2PML_LOG_INFO, "first", true);
  free_log(&log);
}

static void test_timer_ids_and_arguments(void) {
  captured_log log = {0};
  run_script("const a = setTimeout(console.log, 0, 'one', 2, 'three');"
             "const b = setTimeout(function () { 'use strict'; console.log(this === window); }, 0);"
             "console.log(typeof a, a > 0, b > a);"
             "setTimeout(closeEngine, 10);",
             &log);
  CHECK(log.count == 3);
  check_line(&log, 0, P2PML_LOG_INFO, "number true true", true);
  check_line(&log, 1, P2PML_LOG_INFO, "one 2 three", true);
  // `this` is the global object, also in strict code.
  check_line(&log, 2, P2PML_LOG_INFO, "true", true);
  free_log(&log);
}

static void test_timer_delays_are_converted_as_in_a_browser(void) {
  captured_log log = {0};
  run_script("const fired = [];"
             // A timer waits from its own call: the long delays keep the order when the thread
             // pauses between two calls, as on a busy CI machine.
             "setTimeout(() => fired.push('300'), 300);"
             "setTimeout(() => fired.push(\"'200'\"), '200');"
             "setTimeout(() => fired.push('100'), 100);"
             // Each is 0: WebIDL's `long` takes them modulo 2 ** 32.
             "for (const delay of [NaN, -5, Infinity, 2 ** 31, 2 ** 32, undefined, null])"
             "  setTimeout(() => fired.push(String(delay)), delay);"
             "setTimeout(() => { console.log(fired.join()); closeEngine(); }, 500);"
             "try {"
             "  setTimeout(() => {}, { valueOf() { throw new Error('no delay'); } });"
             "} catch (e) { console.log(e.message); }",
             &log);
  CHECK(log.count == 2);
  check_line(&log, 0, P2PML_LOG_INFO, "no delay", true);
  check_line(&log, 1, P2PML_LOG_INFO,
             "NaN,-5,Infinity,2147483648,4294967296,undefined,null,100,'200',300", true);
  free_log(&log);
}

static void test_deeply_nested_timers_wait_at_least_4_ms(void) {
  captured_log log = {0};
  // The first call is not in a timer; the timer it sets is nested 1 deep. The
  // timer set by the one nested 6 deep is the first to wait: gap 6. Only gap 5
  // is checked to be short, so that a pause of the thread rarely fails it.
  run_script("const times = [];"
             "(function tick() {"
             "  times.push(performance.now());"
             "  if (times.length < 10) { setTimeout(tick, 0); return; }"
             "  const gaps = times.slice(1).map((time, i) => time - times[i]);"
             "  console.log(gaps[5] < 4, gaps.slice(6).every((gap) => gap >= 4));"
             "  closeEngine();"
             "})();",
             &log);
  CHECK(log.count == 1);
  check_line(&log, 0, P2PML_LOG_INFO, "true true", true);
  free_log(&log);
}

static void test_a_timer_callback_must_be_a_function(void) {
  captured_log log = {0};
  run_script("for (const args of [['code', 0], []]) {"
             "  try { setTimeout(...args); } catch (e) { console.log(e.name); }"
             "}"
             "closeEngine();",
             &log);
  CHECK(log.count == 2);
  check_line(&log, 0, P2PML_LOG_INFO, "TypeError", true);
  check_line(&log, 1, P2PML_LOG_INFO, "TypeError", true);
  free_log(&log);
}

static void test_an_exception_from_a_timer_is_reported(void) {
  captured_log log = {0};
  run_script("setTimeout(function broken() { throw new Error('timer failed'); }, 0);"
             "setTimeout(() => { console.log('next'); closeEngine(); }, 5);",
             &log);
  CHECK(log.count == 2);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught Error: timer failed\n    at broken (test.js:1",
             false);
  check_line(&log, 1, P2PML_LOG_INFO, "next", true);
  free_log(&log);
}

static void test_promise_jobs_run_after_each_timer(void) {
  captured_log log = {0};
  run_script(
      "const steps = [];"
      "setTimeout(() => {"
      "  steps.push('timer 1'); Promise.resolve().then(() => steps.push('job'));"
      "}, 0);"
      "setTimeout(() => { steps.push('timer 2'); console.log(steps.join()); closeEngine(); }, 0);",
      &log);
  CHECK(log.count == 1);
  check_line(&log, 0, P2PML_LOG_INFO, "timer 1,job,timer 2", true);
  free_log(&log);
}

static void test_performance_now(void) {
  captured_log log = {0};
  run_script("const start = performance.now();"
             "console.log(typeof start, start >= 0);"
             "setTimeout(() => {"
             "  const waited = performance.now() - start;"
             "  console.log(waited >= 20, waited < 10000);"
             "  closeEngine();"
             "}, 20);",
             &log);
  CHECK(log.count == 2);
  check_line(&log, 0, P2PML_LOG_INFO, "number true", true);
  check_line(&log, 1, P2PML_LOG_INFO, "true true", true);
  free_log(&log);
}

static void test_console(void) {
  captured_log log = {0};
  run_script("console.debug('d'); console.log('l'); console.info('i');"
             "console.warn('w'); console.error('e');"
             "console.log('text', 1, null, undefined, { a: 1 }, [1, 2]);"
             "function fail() { return new TypeError('bad'); }\n"
             "console.log('error:', fail());"
             "console.log();"
             "console.log('\\u{1F600}');"
             "console.log(Symbol('s'));"
             "console.log(window === globalThis);"
             "closeEngine();",
             &log);
  CHECK(log.count == 11);
  check_line(&log, 0, P2PML_LOG_DEBUG, "d", true);
  check_line(&log, 1, P2PML_LOG_INFO, "l", true);
  check_line(&log, 2, P2PML_LOG_INFO, "i", true);
  check_line(&log, 3, P2PML_LOG_WARN, "w", true);
  check_line(&log, 4, P2PML_LOG_ERROR, "e", true);
  check_line(&log, 5, P2PML_LOG_INFO, "text 1 null undefined [object Object] 1,2", true);
  // The stack follows the message, without a line break at its end.
  check_line(&log, 6, P2PML_LOG_INFO, "error: TypeError: bad\n    at fail (test.js:1", false);
  CHECK(strchr(log.lines[6], '\0')[-1] != '\n');
  check_line(&log, 7, P2PML_LOG_INFO, "", true);
  // CESU-8, as eval results.
  check_line(&log, 8, P2PML_LOG_INFO, "\xED\xA0\xBD\xED\xB8\x80", true);
  check_line(&log, 9, P2PML_LOG_INFO, "<a value that cannot be converted to a string>", true);
  check_line(&log, 10, P2PML_LOG_INFO, "true", true);
  free_log(&log);
}

static void test_unhandled_rejections_are_reported_once(void) {
  captured_log log = {0};
  run_script("Promise.reject(new Error('lost'));"
             // A handler added by a Promise job is in time.
             "const handled = Promise.reject(new Error('handled'));"
             "Promise.resolve().then(() => handled.catch(() => {}));"
             "(async () => { throw new RangeError('async'); })();"
             "setTimeout(() => {"
             "  const late = Promise.reject(42);"
             // After the report: not reported again.
             "  setTimeout(() => { late.catch(() => {}); closeEngine(); }, 0);"
             "}, 0);",
             &log);
  CHECK(log.count == 3);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught (in promise) Error: lost\n    at <eval>", false);
  check_line(&log, 1, P2PML_LOG_ERROR, "Uncaught (in promise) RangeError: async\n", false);
  check_line(&log, 2, P2PML_LOG_ERROR, "Uncaught (in promise) 42", true);
  free_log(&log);
}

static void test_an_exception_from_a_job_is_reported(void) {
  captured_log log = {0};
  // The garbage collector queues the registry's callback as a job.
  run_script("globalThis.registry = new FinalizationRegistry(() => {"
             "  throw new Error('cleanup failed');"
             "});"
             "registry.register({}, 'held');"
             "runGc();"
             "setTimeout(closeEngine, 10);",
             &log);
  CHECK(log.count == 1);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught Error: cleanup failed", false);
  free_log(&log);
}

// A timer whose callback runs until the engine closes. The close's error is
// not reported (close_when_marked() fails the test on any line), also when it
// rejects the Promise of an async function, or stops the conversion of a
// rejection's reason for its report.
static void test_the_close_error_is_not_reported(void) {
  const char *codes[] = {"setTimeout(() => { mark(); for (;;) {} }, 0)",
                         "setTimeout(async () => { mark(); for (;;) {} }, 0)",
                         "setTimeout(() => {"
                         "  Promise.reject({ toString() { mark(); for (;;) {} } });"
                         "}, 0)"};
  for (size_t i = 0; i < sizeof codes / sizeof codes[0]; i++) {
    eval_task task = close_when_marked(codes[i]);
    CHECK(task.ok);
    p2pml_eval_result_free(&task.result);
  }
}

// A console call after the close stops the JS that calls it, also when the
// close stopped the conversion of its argument.
static void test_console_stops_js_after_close(void) {
  const char *codes[] = {"for (;;) console.log({ toString() { mark(); for (;;) {} } })",
                         "for (;;) { (async () => { mark(); for (;;) {} })(); console.log('x'); }",
                         // The error is uncatchable. One string, in parentheses.
                         ("for (;;) { try { console.log({ toString() { mark(); for (;;) {} } }) } "
                          "catch (e) {} }")};
  for (size_t i = 0; i < sizeof codes / sizeof codes[0]; i++) {
    eval_task task = close_when_marked(codes[i]);
    CHECK(!task.ok && task.result.closed);
    p2pml_eval_result_free(&task.result);
  }
}

static void test_no_timer_starts_after_close(void) {
  atomic_store(&marked, false);
  // The timer is due before the task ends, which closes the engine.
  run_script("setTimeout(mark, 0); for (const end = Date.now() + 5; Date.now() < end;) {}"
             "closeEngine();",
             NULL);
  CHECK(!atomic_load(&marked));
}

static void test_close_frees_pending_timers_and_rejections(void) {
  // Freeing the runtime checks that no JS value leaked.
  run_script("setTimeout(() => {}, 100000, { held: [1, 2] });"
             "Promise.reject(new Error('dropped'));"
             "closeEngine();",
             NULL);
}

static void test_an_exception_from_a_listener_is_reported(void) {
  captured_log log = {0};
  run_script(
      "const target = new EventTarget();"
      "target.addEventListener('x', function broken() { throw new Error('in a listener'); });"
      "target.addEventListener('x', () => console.log('next'));"
      "target.dispatchEvent(new Event('x'));"
      "const controller = new AbortController();"
      "controller.signal.onabort = () => { throw new TypeError('in onabort'); };"
      "controller.signal.addEventListener('abort', () => console.log('after onabort'));"
      "controller.abort();"
      "closeEngine();"
      // After the close: not reported.
      "target.dispatchEvent(new Event('x'));",
      &log);
  CHECK(log.count == 4);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught Error: in a listener\n    at broken (test.js:1",
             false);
  check_line(&log, 1, P2PML_LOG_INFO, "next", true);
  check_line(&log, 2, P2PML_LOG_ERROR, "Uncaught TypeError: in onabort", false);
  check_line(&log, 3, P2PML_LOG_INFO, "after onabort", true);
  free_log(&log);
}

// A close cancels each request that is still open, through the client; not
// one that ended.
static void test_the_close_cancels_open_requests(void) {
  atomic_store(&fake_cancels, 0);
  run_script("fetch('https://example.com/a');"
             "fetch('https://example.com/b');"
             "fetch('https://example.com/ended')"
             "  .then((response) => response.text())"
             "  .then(closeEngine);"
             "const { id } = fakeHttp.started[2];"
             "fakeHttp.respond(id, 200, 'OK', 'https://example.com/ended', []);"
             "fakeHttp.end(id);",
             NULL);
  CHECK(atomic_load(&fake_cancels) == 2);
}

// A response that JS cannot take fails its request, and cancels it: the
// fetch does not wait for a response that it lost.
static void test_an_event_that_js_cannot_take_fails_the_request(void) {
  atomic_store(&fake_cancels, 0);
  captured_log log = {0};
  run_script("const includes = Array.prototype.includes;"
             // fetch.js's listener uses it for each response.
             "Array.prototype.includes = () => { throw new Error('no includes'); };"
             "fetch('https://example.com/a').then("
             "  () => console.log('resolved'),"
             "  (error) => console.log('rejected ' + error.message));"
             "fakeHttp.respond(fakeHttp.started[0].id, 200, 'OK', 'https://example.com/a', []);"
             "setTimeout(() => { Array.prototype.includes = includes; closeEngine(); }, 50);",
             &log);
  CHECK(log.count == 2);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught Error: no includes", false);
  check_line(&log, 1, P2PML_LOG_INFO,
             "rejected Failed to fetch: the engine could not take an event", true);
  CHECK(atomic_load(&fake_cancels) == 1);
  free_log(&log);
}

// A close stops each socket that is still open, through the client; not one
// that closed.
static void test_the_close_stops_open_sockets(void) {
  atomic_store(&fake_ws_cancels, 0);
  run_script("new WebSocket('wss://example.com/a');"
             "const closed = new WebSocket('wss://example.com/b');"
             "closed.onclose = closeEngine;"
             "const { id } = fakeWs.opened[1];"
             "fakeWs.open(id, '', '');"
             "fakeWs.close(id, 1000, '', true, false);",
             NULL);
  CHECK(atomic_load(&fake_ws_cancels) == 1);
}

// A message that JS cannot take fails its socket, and stops it: JS does not
// go on as if it got every message.
static void test_a_message_that_js_cannot_take_fails_the_socket(void) {
  atomic_store(&fake_ws_cancels, 0);
  captured_log log = {0};
  run_script("const typedArray = Object.getPrototypeOf(Uint8Array.prototype);"
             "const buffer = Object.getOwnPropertyDescriptor(typedArray, 'buffer');"
             // websocket.js's listener reads it for each binary message.
             "Object.defineProperty(typedArray, 'buffer', {"
             "  get() { throw new Error('no buffer'); }, configurable: true });"
             "const socket = new WebSocket('wss://example.com/a');"
             "socket.onmessage = () => console.log('message');"
             "socket.onerror = () => console.log('error');"
             "socket.onclose = (event) => {"
             "  console.log('close ' + event.code + ' ' + event.wasClean);"
             "  Object.defineProperty(typedArray, 'buffer', buffer);"
             "  closeEngine();"
             "};"
             "const { id } = fakeWs.opened[0];"
             "fakeWs.open(id, '', '');"
             "fakeWs.message(id, new Uint8Array([1]));"
             "fakeWs.message(id, 'after');",
             &log);
  CHECK(log.count == 3);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught Error: no buffer", false);
  check_line(&log, 1, P2PML_LOG_INFO, "error", true);
  check_line(&log, 2, P2PML_LOG_INFO, "close 1006 false", true);
  CHECK(atomic_load(&fake_ws_cancels) == 1);
  free_log(&log);
}

// Two peer connections of libdatachannel in the engine, connected over the
// loopback, as webrtc_test.js connects them: connect() resolves with
// { offerer, answerer, local, remote }.
#define CONNECT_JS                                                                                 \
  "const nextEvent = (target, type) => new Promise((resolve) =>"                                   \
  "  target.addEventListener(type, resolve, { once: true }));"                                     \
  "const gathered = async (peer) => {"                                                             \
  "  while (peer.iceGatheringState !== 'complete')"                                                \
  "    await nextEvent(peer, 'icegatheringstatechange');"                                          \
  "  const { type, sdp } = peer.localDescription;"                                                 \
  "  return { type, sdp };"                                                                        \
  "};"                                                                                             \
  "const connect = async () => {"                                                                  \
  "  const offerer = new RTCPeerConnection();"                                                     \
  "  const answerer = new RTCPeerConnection();"                                                    \
  "  const local = offerer.createDataChannel('webtorrent');"                                       \
  "  const incoming = nextEvent(answerer, 'datachannel');"                                         \
  "  await offerer.setLocalDescription(await offerer.createOffer());"                              \
  "  await answerer.setRemoteDescription(await gathered(offerer));"                                \
  "  await answerer.setLocalDescription(await answerer.createAnswer());"                           \
  "  await offerer.setRemoteDescription(await gathered(answerer));"                                \
  "  const remote = (await incoming).channel;"                                                     \
  "  if (local.readyState !== 'open') await nextEvent(local, 'open');"                             \
  "  if (remote.readyState !== 'open') await nextEvent(remote, 'open');"                           \
  "  return { offerer, answerer, local, remote };"                                                 \
  "};"

// The close deletes the peer connections that are open, also with data on
// its way: no callback of libdatachannel reaches the engine after its free
// (ASan, while the library's threads go on for a while).
static void test_the_close_deletes_open_peer_connections(void) {
  run_script(CONNECT_JS "connect().then(({ local }) => {"
                        "  const chunk = new Uint8Array(65535);"
                        "  for (let i = 0; i < 64; i++) local.send(chunk);"
                        "  closeEngine();"
                        "}).catch((error) => { console.error(String(error)); closeEngine(); });",
             NULL);
  nanosleep(&(struct timespec){.tv_nsec = 200L * 1000 * 1000}, NULL);
}

// A message that JS cannot take fails its peer connection, which
// libdatachannel deletes: JS gets a failed ICE connection, and its channels
// close.
static void test_a_message_that_js_cannot_take_fails_the_peer(void) {
  captured_log log = {0};
  run_script(CONNECT_JS "const typedArray = Object.getPrototypeOf(Uint8Array.prototype);"
                        "const buffer = Object.getOwnPropertyDescriptor(typedArray, 'buffer');"
                        "connect().then(({ answerer, local, remote }) => {"
                        "  local.send(new Uint8Array([1]));"
                        // webrtc.js's listener reads it for each binary
                        // message, which comes in a later task; its send
                        // too, so after the send.
                        "  Object.defineProperty(typedArray, 'buffer', {"
                        "    get() { throw new Error('no buffer'); }, configurable: true });"
                        "  remote.onmessage = () => console.log('message');"
                        "  remote.onclose = () => {"
                        "    Object.defineProperty(typedArray, 'buffer', buffer);"
                        "    console.log('close ' + answerer.iceConnectionState);"
                        "    closeEngine();"
                        "  };"
                        "}).catch((error) => { console.error(String(error)); closeEngine(); });",
             &log);
  CHECK(log.count == 2);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught Error: no buffer", false);
  check_line(&log, 1, P2PML_LOG_INFO, "close failed", true);
  free_log(&log);
}

// A player event that JS does not take is reported, and the platform learns
// it: the call fails at once there.
static void test_a_player_event_that_js_does_not_take(void) {
  captured_log log = {0};
  run_script("fakePlayer.send('unknown', 5);"
             "setTimeout(() => {"
             "  console.log(fakePlayer.answers.map((a) => a.id + ' ' + a.kind).join());"
             "  closeEngine();"
             "}, 50);",
             &log);
  CHECK(log.count == 2);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught TypeError", false);
  check_line(&log, 1, P2PML_LOG_INFO, "5 notTaken", true);
  free_log(&log);
}

// The close frees the core and its open load with the runtime: no JS and no
// answer of the fake client runs on the freed runtime, and nothing leaks
// (ASan).
static void test_the_close_with_a_load_open(void) {
  run_script("const base = 'https://example.com/hls/';"
             "fakePlayer.send('start', 0, '{}');"
             "fakePlayer.send('manifest', 0, base + 'media.m3u8', undefined,"
             "  '#EXTM3U\\n#EXT-X-TARGETDURATION:4\\n#EXTINF:4,\\ns.ts\\n#EXT-X-ENDLIST\\n');"
             "fakePlayer.send('load', 1, base + 's.ts');"
             "let tries = 0;"
             "const wait = () => {"
             "  if (++tries > 200) console.error('no request of s.ts');"
             "  if (tries > 200 || fakeHttp.started.some((r) => r.url === base + 's.ts')) {"
             "    closeEngine();"
             "  } else {"
             "    setTimeout(wait, 10);"
             "  }"
             "};"
             "wait();",
             NULL);
  nanosleep(&(struct timespec){.tv_nsec = 100L * 1000 * 1000}, NULL);
}

// destroy() fails the open loads also when the core's destroy() throws: the
// error is reported, and no load waits for good.
static void test_destroy_answers_when_it_throws(void) {
  captured_log log = {0};
  run_script("const base = 'https://example.com/hls/';"
             "import('p2p-media-loader-core').then(({ Core }) => {"
             "  const destroy = Core.prototype.destroy;"
             "  Core.prototype.destroy = function () {"
             "    destroy.call(this);"
             "    throw new Error('destroy failed');"
             "  };"
             "  fakePlayer.send('start', 0, '{}');"
             "  fakePlayer.send('manifest', 0, base + 'media.m3u8', undefined,"
             "    '#EXTM3U\\n#EXT-X-TARGETDURATION:4\\n#EXTINF:4,\\ns.ts\\n#EXT-X-ENDLIST\\n');"
             "  fakePlayer.send('load', 1, base + 's.ts');"
             "  let tries = 0;"
             "  const wait = () => {"
             "    if (!fakeHttp.started.some((r) => r.url === base + 's.ts')) {"
             "      if (++tries > 200) {"
             "        console.error('no request of s.ts');"
             "        closeEngine();"
             "        return;"
             "      }"
             "      setTimeout(wait, 10);"
             "      return;"
             "    }"
             "    fakePlayer.send('destroy', 0);"
             "    setTimeout(() => {"
             "      Core.prototype.destroy = destroy;"
             "      const answers = fakePlayer.answers.filter((a) => a.id === 1);"
             "      console.log(answers.map((a) => a.kind + ' ' + a.type).join());"
             "      closeEngine();"
             "    }, 50);"
             "  };"
             "  wait();"
             "});",
             &log);
  CHECK(log.count == 2);
  check_line(&log, 0, P2PML_LOG_ERROR, "Uncaught Error: destroy failed", false);
  check_line(&log, 1, P2PML_LOG_INFO, "fail aborted", true);
  free_log(&log);
}

// An event after the close is not taken, and its copy is freed (ASan).
static void test_an_event_after_the_close_is_freed(void) {
  p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
  CHECK(engine != NULL);
  post_close(engine);
  CHECK(pthread_join(start(engine), NULL) == 0);
  const char *const headers[] = {"a", "b"};
  const uint8_t bytes[] = {1, 2, 3};
  CHECK(!p2pml_http_response(engine, 1, 200, "OK", "https://example.com/", 1, headers));
  CHECK(!p2pml_http_data(engine, 1, bytes, sizeof bytes));
  CHECK(!p2pml_http_end(engine, 1));
  CHECK(!p2pml_http_fail(engine, 1, "late"));
  CHECK(!p2pml_ws_open(engine, 1, "chat", ""));
  CHECK(!p2pml_ws_message(engine, 1, true, bytes, sizeof bytes));
  CHECK(!p2pml_ws_close(engine, 1, 1000, bytes, sizeof bytes, true, false));
  p2pml_engine_free(engine);
}

// Runs each JS test file (test/js) after the setup scripts, in a new engine.
// Fails on the first log line, such as the report of a failed test, and when
// a file runs no test.
static void test_js_files(void) {
  eval_task *setup = calloc((size_t)p2pml_test_setup_count, sizeof *setup);
  CHECK(setup != NULL);
  for (int i = 0; i < p2pml_test_scripts_count; i++) {
    p2pml_engine *engine = p2pml_engine_new(USER_AGENT);
    CHECK(engine != NULL);
    CHECK(p2pml_engine_post(engine, add_test_globals, no_discard, NULL));
    for (int j = 0; j < p2pml_test_setup_count; j++) {
      setup[j] = (eval_task){.code = (const char *)p2pml_test_setup[j].source};
      post_eval(engine, &setup[j]);
    }
    eval_task tests = {.code = (const char *)p2pml_test_scripts[i].source};
    eval_task count = {.code = "testsFinished()"};
    post_eval(engine, &tests);
    // testsFinished() closes the engine when the async tests have finished.
    post_eval(engine, &count);
    stop(engine, start(engine));
    for (int j = 0; j < p2pml_test_setup_count; j++) {
      if (!setup[j].ok) {
        fprintf(stderr, "%s threw: %s\n", p2pml_test_setup[j].name, setup[j].result.error);
      }
      CHECK(setup[j].ok);
      p2pml_eval_result_free(&setup[j].result);
    }
    if (!tests.ok) {
      fprintf(stderr, "%s threw: %s\n", p2pml_test_scripts[i].name, tests.result.error);
    }
    CHECK(tests.ok && count.ok && atoi(count.result.value) > 0);
    p2pml_eval_result_free(&tests.result);
    p2pml_eval_result_free(&count.result);
  }
  free(setup);
}

int main(void) {
  test_close_without_tasks();
  test_tasks_run_in_order();
  test_tasks_from_many_threads_run_once();
  test_promise_jobs_run_before_the_next_task();
  test_close_from_a_task_discards_the_rest();
  test_close_before_run_discards_all();
  test_free_without_run_discards_all();
  test_no_promise_job_runs_after_close();
  test_close_stops_running_js();
  test_no_script_runs_after_close();
  test_a_script_that_closes_the_engine_fails();
  test_eval_gives_the_value();
  test_eval_gives_cesu8();
  test_eval_gives_the_exception_and_its_stack();
  test_eval_of_a_thrown_primitive_has_no_stack();
  test_eval_of_a_value_string_cannot_convert();
  test_timers_run_by_deadline_then_by_call();
  test_clear_timeout();
  test_timer_ids_and_arguments();
  test_timer_delays_are_converted_as_in_a_browser();
  test_deeply_nested_timers_wait_at_least_4_ms();
  test_a_timer_callback_must_be_a_function();
  test_an_exception_from_a_timer_is_reported();
  test_promise_jobs_run_after_each_timer();
  test_performance_now();
  test_console();
  test_unhandled_rejections_are_reported_once();
  test_an_exception_from_a_job_is_reported();
  test_the_close_error_is_not_reported();
  test_console_stops_js_after_close();
  test_no_timer_starts_after_close();
  test_close_frees_pending_timers_and_rejections();
  test_an_exception_from_a_listener_is_reported();
  test_the_close_cancels_open_requests();
  test_an_event_after_the_close_is_freed();
  test_the_close_stops_open_sockets();
  test_a_message_that_js_cannot_take_fails_the_socket();
  test_the_close_deletes_open_peer_connections();
  test_a_message_that_js_cannot_take_fails_the_peer();
  test_an_event_that_js_cannot_take_fails_the_request();
  test_a_player_event_that_js_does_not_take();
  test_the_close_with_a_load_open();
  test_destroy_answers_when_it_throws();
  test_js_files();
  puts("engine tests passed");
  return 0;
}
