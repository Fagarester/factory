/* JNI for com.factorynative.Lua: Lua 5.4 (MIT, built in statically) for the own controls' keys (CustomKeys).
 * One state per layout, used on the UI thread only. Scripts get the base, string, table, math, utf8 and coroutine
 * libraries — no files, no os — and one function into the app: host(name, ...), which calls
 * Lua.host(state, name, args) in Java. A call from Java may run at most STEPS_MAX instructions (a loop for ever ends
 * with an error) and a state may use at most MEM_MAX bytes. */
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "lua.h"
#include "lauxlib.h"
#include "lualib.h"

#define FN(name) Java_com_factorynative_Lua_##name
#define MEM_MAX ((size_t)32 << 20)
#define STEPS_MAX 20000000L
#define HOOK_EVERY 10000

typedef struct {
    lua_State *L;
    size_t mem;
    long steps;
} State;

static JNIEnv *cur;  /* the env of the Java call that runs Lua now (UI thread) */
static jclass lua_cls, double_cls, bool_cls, string_cls, object_cls, darr_cls;
static jmethodID host_mid, double_of, double_value, bool_of, bool_value;

static void *alloc(void *ud, void *ptr, size_t osize, size_t nsize) {
    State *s = ud;
    if (!ptr) osize = 0;
    if (nsize == 0) {
        free(ptr);
        s->mem -= osize;
        return NULL;
    }
    if (nsize > osize && s->mem + (nsize - osize) > MEM_MAX) return NULL;  /* Lua raises "not enough memory" */
    void *p = realloc(ptr, nsize);
    if (p) s->mem = s->mem - osize + nsize;
    return p;
}

static void hook(lua_State *L, lua_Debug *ar) {
    (void)ar;
    void *ud;
    lua_getallocf(L, &ud);
    State *s = ud;
    s->steps += HOOK_EVERY;
    if (s->steps > STEPS_MAX) luaL_error(L, "the script runs too long (a loop without end?)");
}

/* host(name, ...) -> Lua.host(state, name, Object[]): numbers as Double, booleans as Boolean, strings, nil as null,
 * anything else as its text. Back: Double / Boolean / String / double[] (several numbers) / null (nothing). */
static int l_host(lua_State *L) {
    JNIEnv *env = cur;
    void *ud;
    lua_getallocf(L, &ud);
    const char *name = luaL_checkstring(L, 1);
    int n = lua_gettop(L) - 1;
    jobjectArray args = (*env)->NewObjectArray(env, n, object_cls, NULL);
    for (int i = 0; i < n; i++) {
        int at = i + 2;
        jobject o = NULL;
        switch (lua_type(L, at)) {
            case LUA_TNUMBER:
                o = (*env)->CallStaticObjectMethod(env, double_cls, double_of, (jdouble)lua_tonumber(L, at));
                break;
            case LUA_TBOOLEAN:
                o = (*env)->CallStaticObjectMethod(env, bool_cls, bool_of, (jboolean)lua_toboolean(L, at));
                break;
            case LUA_TNIL:
                break;
            default:
                o = (*env)->NewStringUTF(env, luaL_tolstring(L, at, NULL));
                lua_pop(L, 1);
                break;
        }
        (*env)->SetObjectArrayElement(env, args, i, o);
        if (o) (*env)->DeleteLocalRef(env, o);
    }
    jstring jname = (*env)->NewStringUTF(env, name);
    jobject r = (*env)->CallStaticObjectMethod(env, lua_cls, host_mid, (jlong)(intptr_t)ud, jname, args);
    (*env)->DeleteLocalRef(env, jname);
    (*env)->DeleteLocalRef(env, args);
    if ((*env)->ExceptionCheck(env)) {
        jthrowable t = (*env)->ExceptionOccurred(env);
        (*env)->ExceptionClear(env);
        jclass tc = (*env)->GetObjectClass(env, t);
        jmethodID msg = (*env)->GetMethodID(env, tc, "getMessage", "()Ljava/lang/String;");
        jstring m = (jstring)(*env)->CallObjectMethod(env, t, msg);
        (*env)->ExceptionClear(env);
        char buf[300] = "host error";
        if (m) {
            const char *c = (*env)->GetStringUTFChars(env, m, NULL);
            snprintf(buf, sizeof buf, "%s", c);
            (*env)->ReleaseStringUTFChars(env, m, c);
        }
        return luaL_error(L, "%s", buf);
    }
    if (!r) return 0;
    int out = 1;
    if ((*env)->IsInstanceOf(env, r, double_cls)) {
        lua_pushnumber(L, (*env)->CallDoubleMethod(env, r, double_value));
    } else if ((*env)->IsInstanceOf(env, r, bool_cls)) {
        lua_pushboolean(L, (*env)->CallBooleanMethod(env, r, bool_value));
    } else if ((*env)->IsInstanceOf(env, r, string_cls)) {
        const char *c = (*env)->GetStringUTFChars(env, (jstring)r, NULL);
        lua_pushstring(L, c);
        (*env)->ReleaseStringUTFChars(env, (jstring)r, c);
    } else if ((*env)->IsInstanceOf(env, r, darr_cls)) {
        jsize len = (*env)->GetArrayLength(env, (jdoubleArray)r);
        jdouble *d = (*env)->GetDoubleArrayElements(env, (jdoubleArray)r, NULL);
        luaL_checkstack(L, len, "host");
        for (jsize i = 0; i < len; i++) lua_pushnumber(L, d[i]);
        (*env)->ReleaseDoubleArrayElements(env, (jdoubleArray)r, d, JNI_ABORT);
        out = len;
    } else {
        out = 0;
    }
    (*env)->DeleteLocalRef(env, r);
    return out;
}

static int traceback(lua_State *L) {
    const char *m = lua_tostring(L, 1);
    luaL_traceback(L, L, m ? m : "(error object is not a string)", 1);
    return 1;
}

/* Runs the function on the top with nargs arguments; the error text (with the call chain) or NULL. */
static jstring protected_call(JNIEnv *env, State *s, int nargs) {
    lua_State *L = s->L;
    int base = lua_gettop(L) - nargs;
    lua_pushcfunction(L, traceback);
    lua_insert(L, base);
    s->steps = 0;
    JNIEnv *outer = cur;
    cur = env;
    int r = lua_pcall(L, nargs, 0, base);
    cur = outer;
    jstring err = NULL;
    if (r != LUA_OK) {
        err = (*env)->NewStringUTF(env, lua_tostring(L, -1) ? lua_tostring(L, -1) : "error");
        lua_pop(L, 1);
    }
    lua_remove(L, base);
    return err;
}

static int cache(JNIEnv *env) {
    if (lua_cls) return 1;
    jclass c;
#define GLOBAL(var, name) c = (*env)->FindClass(env, name); if (!c) return 0; var = (*env)->NewGlobalRef(env, c);
    GLOBAL(lua_cls, "com/factorynative/Lua")
    GLOBAL(double_cls, "java/lang/Double")
    GLOBAL(bool_cls, "java/lang/Boolean")
    GLOBAL(string_cls, "java/lang/String")
    GLOBAL(object_cls, "java/lang/Object")
    GLOBAL(darr_cls, "[D")
#undef GLOBAL
    host_mid = (*env)->GetStaticMethodID(env, lua_cls, "host", "(JLjava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;");
    double_of = (*env)->GetStaticMethodID(env, double_cls, "valueOf", "(D)Ljava/lang/Double;");
    double_value = (*env)->GetMethodID(env, double_cls, "doubleValue", "()D");
    bool_of = (*env)->GetStaticMethodID(env, bool_cls, "valueOf", "(Z)Ljava/lang/Boolean;");
    bool_value = (*env)->GetMethodID(env, bool_cls, "booleanValue", "()Z");
    return host_mid && double_of && double_value && bool_of && bool_value;
}

/* A new state (its handle, also the "state" Lua.host gets), or 0. */
JNIEXPORT jlong JNICALL FN(create)(JNIEnv *env, jclass cls) {
    if (!cache(env)) return 0;
    State *s = calloc(1, sizeof *s);
    if (!s) return 0;
    lua_State *L = lua_newstate(alloc, s);
    if (!L) {
        free(s);
        return 0;
    }
    s->L = L;
    static const luaL_Reg libs[] = {
        {LUA_GNAME, luaopen_base}, {LUA_TABLIBNAME, luaopen_table}, {LUA_STRLIBNAME, luaopen_string},
        {LUA_MATHLIBNAME, luaopen_math}, {LUA_UTF8LIBNAME, luaopen_utf8}, {LUA_COLIBNAME, luaopen_coroutine},
        {NULL, NULL}};
    for (const luaL_Reg *l = libs; l->func; l++) {
        luaL_requiref(L, l->name, l->func, 1);
        lua_pop(L, 1);
    }
    /* scripts come from the app only (the prelude keeps load for the keys' code, text only, and removes it) */
    static const char *const removed[] = {"dofile", "loadfile", NULL};
    for (const char *const *r = removed; *r; r++) {
        lua_pushnil(L);
        lua_setglobal(L, *r);
    }
    lua_register(L, "host", l_host);
    lua_sethook(L, hook, LUA_MASKCOUNT, HOOK_EVERY);
    return (jlong)(intptr_t)s;
}

JNIEXPORT void JNICALL FN(destroy)(JNIEnv *env, jclass cls, jlong h) {
    State *s = (State *)(intptr_t)h;
    if (!s) return;
    lua_close(s->L);
    free(s);
}

/* Compiles and runs a chunk (text only); its results are dropped. The error text or null. */
JNIEXPORT jstring JNICALL FN(run)(JNIEnv *env, jclass cls, jlong h, jstring name, jstring code) {
    State *s = (State *)(intptr_t)h;
    if (!s) return (*env)->NewStringUTF(env, "no Lua state");
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    const char *c = (*env)->GetStringUTFChars(env, code, NULL);
    char chunk[128];
    snprintf(chunk, sizeof chunk, "=%s", n);
    int r = luaL_loadbufferx(s->L, c, strlen(c), chunk, "t");
    (*env)->ReleaseStringUTFChars(env, code, c);
    (*env)->ReleaseStringUTFChars(env, name, n);
    if (r != LUA_OK) {
        jstring err = (*env)->NewStringUTF(env, lua_tostring(s->L, -1) ? lua_tostring(s->L, -1) : "syntax error");
        lua_pop(s->L, 1);
        return err;
    }
    return protected_call(env, s, 0);
}

/* Compiles a chunk only: the syntax error or null. */
JNIEXPORT jstring JNICALL FN(check)(JNIEnv *env, jclass cls, jlong h, jstring name, jstring code) {
    State *s = (State *)(intptr_t)h;
    if (!s) return (*env)->NewStringUTF(env, "no Lua state");
    const char *n = (*env)->GetStringUTFChars(env, name, NULL);
    const char *c = (*env)->GetStringUTFChars(env, code, NULL);
    char chunk[128];
    snprintf(chunk, sizeof chunk, "=%s", n);
    int r = luaL_loadbufferx(s->L, c, strlen(c), chunk, "t");
    (*env)->ReleaseStringUTFChars(env, code, c);
    (*env)->ReleaseStringUTFChars(env, name, n);
    jstring err = NULL;
    if (r != LUA_OK) err = (*env)->NewStringUTF(env, lua_tostring(s->L, -1) ? lua_tostring(s->L, -1) : "syntax error");
    lua_pop(s->L, 1);
    return err;
}

/* Calls the global function fn(s, a, b, c) if there is one. The error text or null. */
JNIEXPORT jstring JNICALL FN(call)(JNIEnv *env, jclass cls, jlong h, jstring fn, jstring str, jdouble a, jdouble b, jdouble c) {
    State *s = (State *)(intptr_t)h;
    if (!s) return (*env)->NewStringUTF(env, "no Lua state");
    const char *f = (*env)->GetStringUTFChars(env, fn, NULL);
    int t = lua_getglobal(s->L, f);
    (*env)->ReleaseStringUTFChars(env, fn, f);
    if (t != LUA_TFUNCTION) {
        lua_pop(s->L, 1);
        return NULL;
    }
    if (str) {
        const char *c = (*env)->GetStringUTFChars(env, str, NULL);
        lua_pushstring(s->L, c);
        (*env)->ReleaseStringUTFChars(env, str, c);
    } else {
        lua_pushnil(s->L);
    }
    lua_pushnumber(s->L, a);
    lua_pushnumber(s->L, b);
    lua_pushnumber(s->L, c);
    return protected_call(env, s, 4);
}

/* Bytes the state uses now. */
JNIEXPORT jlong JNICALL FN(memory)(JNIEnv *env, jclass cls, jlong h) {
    State *s = (State *)(intptr_t)h;
    return s ? (jlong)s->mem : 0;
}
