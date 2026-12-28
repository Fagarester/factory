// Frame generation: which sprite of the last frame is which one of this frame (no Vulkan here; tests/framegen).
#pragma once
#include <stddef.h>
#include <stdint.h>

typedef struct {
  float p[4][2];   // the corners, in the scene's pixels
  float uv[4][2];  // the corners in the atlas (0: not known)
  float cx, cy, size, area;
  float vx, vy;    // its own way since the frame before, the camera's taken off; smoothed for an animated one (fg_pair)
  uint32_t tint, age;  // age: frames in a row it was followed as an animated one
  uint64_t key;    // its picture in the atlas, with the program: the same thing in the same phase of its animation
  uint64_t kind;   // program and target only: may be another phase of the same thing
  uint32_t bar;    // a piece of a bar (health): alike pieces side by side, paired by their order
} fg_quad;

typedef struct {
  fg_quad *q;
  uint32_t n, cap;
} fg_quads;

// Where the last frame's picture is in this one: now = s * last + (tx, ty)
typedef struct {
  float s, tx, ty;
  float hx, hy;    // s == 1: the way from the last frame to the one between, whole pixels (the ground is copied)
} fg_camera;

fg_quad *fg_quad_add(fg_quads *l);         // room for one more, or NULL
int fg_quads_room(fg_quads *l, uint32_t n);  // for that many in all; 0: no memory
// fn(ctx, 0 ... n - 1), on this thread and a few helpers, in any order; back when all are done
void fg_hands(int many);  // 0: this thread alone (waking the others costs up to half a millisecond)
void fg_parallel(void (*fn)(void *ctx, uint32_t i), void *ctx, uint32_t n);
void fg_quad_done(fg_quad *q);             // its corners are in: centre and size
uint64_t fg_hash(uint64_t h, const void *data, size_t n);

// 0: not the same view (the player jumped, the map was opened)
int fg_find_camera(const fg_quads *last, const fg_quads *now, fg_camera *cam);
// match[i]: the index in last of now's i-th, or -1; same[i]: with the same picture, 2: standing where it stood
// Their ways are kept in now for the next frame's pairs
void fg_pair(const fg_quads *last, fg_quads *now, const fg_camera *cam, int32_t *match, uint8_t *same);
// The corners of now's i-th in the frame between
void fg_middle(const fg_quads *last, const fg_quads *now, const fg_camera *cam, const int32_t *match, const uint8_t *same,
               uint32_t i, float out[4][2]);
// An animated one: the picture half way between its two, when there is one there (a sheet has its phases in a row). now's
// pictures are learnt first (fg_learn). 0: none, this frame's stays
void fg_learn(const fg_quad *q, uint32_t n);  // from any thread
int fg_phase(const fg_quad *last, const fg_quad *now, float uv[4][2]);
