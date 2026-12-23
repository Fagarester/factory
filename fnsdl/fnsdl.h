// Shared parts of libfnsdl's SDL layer: the real SDL3 functions and the pieces around the game's frame and its
// events (fnsdl.c entry and events, frame.c swap, background.c background run and the game's sound).
#pragma once
#include <SDL3/SDL.h>
#define SDL_MAIN_NOIMPL
#include <SDL3/SDL_main.h>
#include <SDL3/SDL_vulkan.h>
#include <jni.h>
#include "core/SDL_core_unsupported.h"
#include "video/SDL_video_unsupported.h"
// Windows-only type, appears in the jump table on every platform.
typedef bool(SDLCALL *SDL_WindowsMessageHook)(void *userdata, void *msg);

#include "../common/fnlog.h"
#include "app.h"

// Same X-macro as SDL_dynapi.c builds its table with.
#define SDL_DYNAPI_PROC(rc, fn, params, args, ret) rc(SDLCALL *fn) params;
typedef struct {
#include "dynapi/SDL_dynapi_procs.h"
} jump_table;
#undef SDL_DYNAPI_PROC

extern jump_table real;  // the real SDL3 functions
extern long frame_no;    // swaps so far

double fnsdl_now(void);  // seconds, CLOCK_MONOTONIC
void fnsdl_sleep_until(double t);

// frame.c
bool SDLCALL fn_GL_SwapWindow(SDL_Window *win);
extern SDL_Window *vk_win;  // the window of the Vulkan renderer
extern int vk_android;      // Vulkan on Android: the window has no OpenGL, fnvk presents itself

// background.c: "Работать в фоне" and the game's audio devices
extern int bg_block_set;  // SDL_ANDROID_BLOCK_ON_PAUSE=0 was set: the waiting is ours (OpenGL ES on Android)
int background_swap(void);        // in the background on our pbuffer: the swap is only paced; 1 = done
void bg_note_context(void);       // at each swap while the window shows
void background_live(void);       // at each event poll
int bg_on_pbuffer(void);
bool bg_poll(SDL_Event *e);       // the event poll while running in the background
int bg_hide_event(const SDL_Event *e);
// sound.c: the game's short sounds in less memory
int sound_known(void);
void sound_live(void);  // the precision changed in the menu
SDL_AudioStream *SDLCALL fn_CreateAudioStream(const SDL_AudioSpec *src, const SDL_AudioSpec *dst);
int SDLCALL fn_GetAudioStreamAvailable(SDL_AudioStream *stream);
int SDLCALL fn_GetAudioStreamData(SDL_AudioStream *stream, void *buf, int len);

void game_audio_live(void);       // the game's sound volume follows the app's (walkie-talkie)
SDL_AudioDeviceID SDLCALL fn_OpenAudioDevice(SDL_AudioDeviceID devid, const SDL_AudioSpec *spec);
SDL_AudioStream *SDLCALL fn_OpenAudioDeviceStream(SDL_AudioDeviceID devid, const SDL_AudioSpec *spec,
                                                  SDL_AudioStreamCallback cb, void *ud);
