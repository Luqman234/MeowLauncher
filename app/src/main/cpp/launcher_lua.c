#define _POSIX_C_SOURCE 200809L
#include <jni.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <time.h>

#include "lua/lauxlib.h"
#include "lua/lualib.h"

#define FILE_LIMIT (128 * 1024)
#define SOURCE_LIMIT (512 * 1024)
#define MEMORY_LIMIT (8U * 1024 * 1024)
#define RESULT_LIMIT (256 * 1024)
#define HOOK_INTERVAL 1000
#define MAX_TICKS 1000
#define MAX_CALL_DEPTH 128
#define TIME_LIMIT_NS INT64_C(300000000)

typedef struct {
    size_t used;
    int ticks;
    int call_depth;
    int64_t started;
    JNIEnv *env;
    jbyteArray bootstrap;
    jobjectArray files;
    char *scratch;
} Evaluation;

static void *bounded_alloc(void *data, void *ptr, size_t old_size, size_t new_size) {
    Evaluation *evaluation = data;
    if (ptr == NULL) old_size = 0; /* For a new object Lua supplies a type tag. */
    if (new_size == 0) {
        free(ptr);
        evaluation->used -= old_size;
        return NULL;
    }
    if (new_size > old_size && new_size - old_size > MEMORY_LIMIT - evaluation->used)
        return NULL;
    void *result = realloc(ptr, new_size);
    if (result != NULL) evaluation->used = evaluation->used - old_size + new_size;
    return result;
}

static int64_t monotonic_ns(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
    return (int64_t)ts.tv_sec * INT64_C(1000000000) + ts.tv_nsec;
}

static void budget_error(lua_State *state, const char *message) {
    lua_Debug frame;
    for (int level = 0; level < MAX_CALL_DEPTH && lua_getstack(state, level, &frame); ++level) {
        if (lua_getinfo(state, "Sl", &frame) && frame.source[0] == '@' && frame.currentline > 0) {
            lua_pushfstring(state, "%s:%d: %s", frame.source + 1, frame.currentline, message);
            lua_error(state);
            return;
        }
    }
    lua_pushstring(state, message);
    lua_error(state);
}

static void check_budget(lua_State *state, lua_Debug *debug) {
    void *data;
    lua_getallocf(state, &data);
    Evaluation *evaluation = data;
    if (debug->event == LUA_HOOKCALL && ++evaluation->call_depth > MAX_CALL_DEPTH)
        budget_error(state, "Lua call depth limit exceeded");
    if (debug->event == LUA_HOOKRET && evaluation->call_depth > 0)
        --evaluation->call_depth;
    if (debug->event == LUA_HOOKCOUNT &&
        (++evaluation->ticks >= MAX_TICKS || monotonic_ns() - evaluation->started > TIME_LIMIT_NS))
        budget_error(state, "Lua execution limit exceeded (instruction or time budget)");
}

/* Copy JNI references before pushing to Lua, so a Lua longjmp holds no JNI array pin. */
static int copy_input(Evaluation *evaluation, jbyteArray input, int limit) {
    JNIEnv *env = evaluation->env;
    if (input == NULL) return -1;
    jsize size = (*env)->GetArrayLength(env, input);
    if (size > limit) return -1;
    (*env)->GetByteArrayRegion(env, input, 0, size, (jbyte *)evaluation->scratch);
    return (*env)->ExceptionCheck(env) ? -1 : size;
}

static int evaluate(lua_State *state) {
    Evaluation *evaluation = lua_touserdata(state, 1);
    JNIEnv *env = evaluation->env;
    const luaL_Reg libraries[] = {
        {LUA_GNAME, luaopen_base}, {LUA_MATHLIBNAME, luaopen_math},
        {LUA_STRLIBNAME, luaopen_string}, {LUA_TABLIBNAME, luaopen_table},
        {LUA_UTF8LIBNAME, luaopen_utf8}, {LUA_DBLIBNAME, luaopen_debug},
        {NULL, NULL},
    };
    for (const luaL_Reg *lib = libraries; lib->name != NULL; ++lib) {
        luaL_requiref(state, lib->name, lib->func, 1);
        lua_pop(state, 1);
    }

    int size = copy_input(evaluation, evaluation->bootstrap, FILE_LIMIT);
    if (size < 0) return luaL_error(state, "Invalid launcher bootstrap");
    if (luaL_loadbufferx(state, evaluation->scratch, (size_t)size, "=launcher bootstrap", "t") != LUA_OK)
        return lua_error(state);

    jsize count = (*env)->GetArrayLength(env, evaluation->files);
    if (count > 256 || count % 2 != 0) return luaL_error(state, "Invalid Lua file list");
    lua_createtable(state, 0, count / 2);
    int total = 0;
    for (jsize i = 0; i < count; ++i) {
        jbyteArray input = (*env)->GetObjectArrayElement(env, evaluation->files, i);
        size = copy_input(evaluation, input, i % 2 == 0 ? 240 : FILE_LIMIT);
        if (input != NULL) (*env)->DeleteLocalRef(env, input);
        if (size < 0) return luaL_error(state, "Invalid Lua input");
        if (i % 2 != 0 && (total += size) > SOURCE_LIMIT)
            return luaL_error(state, "Lua source limit exceeded");
        lua_pushlstring(state, evaluation->scratch, (size_t)size);
        if (i % 2 != 0) lua_rawset(state, -3);
    }

    evaluation->started = monotonic_ns();
    lua_sethook(state, check_budget, LUA_MASKCOUNT | LUA_MASKCALL | LUA_MASKRET, HOOK_INTERVAL);
    lua_call(state, 1, 1);
    return 1;
}

static jbyteArray make_result(JNIEnv *env, jbyte code, const char *value, size_t size) {
    if ((*env)->ExceptionCheck(env)) return NULL;
    jbyteArray result = (*env)->NewByteArray(env, (jsize)size + 1);
    if (result == NULL) return NULL;
    (*env)->SetByteArrayRegion(env, result, 0, 1, &code);
    if (size != 0 && !(*env)->ExceptionCheck(env))
        (*env)->SetByteArrayRegion(env, result, 1, (jsize)size, (const jbyte *)value);
    return result;
}

JNIEXPORT jbyteArray JNICALL Java_dev_hyprlauncher_config_NativeLua_run(
    JNIEnv *env, jclass type, jbyteArray bootstrap, jobjectArray files
) {
    (void)type;
    if (bootstrap == NULL || files == NULL) return make_result(env, 3, NULL, 0);
    Evaluation evaluation = {.env = env, .bootstrap = bootstrap, .files = files};
    evaluation.scratch = malloc(FILE_LIMIT);
    if (evaluation.scratch == NULL) return make_result(env, 2, NULL, 0);
    lua_State *state = lua_newstate(bounded_alloc, &evaluation);
    if (state == NULL) {
        free(evaluation.scratch);
        return make_result(env, 2, NULL, 0);
    }

    lua_pushcfunction(state, evaluate);
    lua_pushlightuserdata(state, &evaluation);
    int status = lua_pcall(state, 1, 1, 0);
    size_t size = 0;
    const char *value = lua_type(state, -1) == LUA_TSTRING ? lua_tolstring(state, -1, &size) : NULL;
    jbyte code = 3;
    if (status == LUA_ERRMEM) {
        code = 2;
        size = 0;
    } else if (value != NULL && size <= RESULT_LIMIT) {
        code = status == LUA_OK ? 0 : 1;
        if (code == 1 && size > 4096) size = 4096;
    } else {
        size = 0;
    }
    jbyteArray result = make_result(env, code, value, size);
    lua_close(state);
    free(evaluation.scratch);
    return result;
}
