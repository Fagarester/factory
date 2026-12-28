// A ready-made network on Qualcomm's NPU (Hexagon, through their QNN library), for the frame generator (nvk/nvk_npu.h). The file
// of the network is a context the library has compiled before for this very NPU.
#pragma once
#include <android/hardware_buffer.h>

typedef struct {
  AHardwareBuffer *mem[2];  // plain memory the GPU and the NPU both see; two, for two frames at a time
  int h, w, c;           // bytes: row by row, all of a point together
  float scale;           // a number is (byte - zero) * scale
  int zero;
} npu_part;
typedef struct {
  int nin, nout;
  npu_part in[2], out[2];
  float gain[8];  // the network's own
} npu_net;

void npu_start(void);          // on a thread of its own; once
const npu_net *npu_get(void);  // NULL: not ready, or there is none
int npu_run(int turn, double *ms);  // with which of the two; 0: failed; from one thread only
void npu_clock(int on);       // 0: it may rest
const char *npu_why(void);     // why there is none, or which it is
