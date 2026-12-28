#include "npu.h"

#include <stdatomic.h>
#include <stddef.h>

#if __has_include("QnnInterface.h")
#include <dlfcn.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

#include "../../common/fnlog.h"
#include "HTP/QnnHtpDevice.h"
#include "HTP/QnnHtpPerfInfrastructure.h"
#include "QnnInterface.h"

#define npu_log(...) FNLOG(FNLOG_VK, "npu: " __VA_ARGS__)

#define SLOW 11.0  // ms a frame: of 16.7, the GPU needs some of it too

static npu_net net;
static atomic_int state;  // 1: ready, -1: none
static char why[200] = "it is being started";
static QNN_INTERFACE_VER_TYPE q;
static Qnn_GraphHandle_t graph;
static Qnn_Tensor_t in[2][2], out[2][2];  // by turns

typedef struct {
  char magic[4];  // FNC2
  int32_t n, size;
  float gain[8];
  struct {
    int32_t id, out, h, w, c, zero;
    float scale;
  } t[4];  // n of them, then the context
} head;

static int no(const char *what, unsigned long code) {
  snprintf(why, sizeof why, "%s (%lu)", what, code);
  npu_log("%s", why);
  atomic_store(&state, -1);
  return 0;
}

// The folder this library is in: the app's native libraries, the NPU's own half (…Skel.so) is looked for there too
static int here(char *dir, size_t n) {
  Dl_info i;
  if (!dladdr((void *)&here, &i) || !i.dli_fname) return 0;
  const char *e = strrchr(i.dli_fname, '/');
  if (!e || (size_t)(e - i.dli_fname) >= n) return 0;
  memcpy(dir, i.dli_fname, (size_t)(e - i.dli_fname));
  dir[e - i.dli_fname] = 0;
  return 1;
}

// The file descriptor under a hardware buffer: the system sends it through a socket, that is the only public way
static int fd_of(AHardwareBuffer *b) {
  int s[2], fd = -1;
  if (socketpair(AF_UNIX, SOCK_STREAM, 0, s)) return -1;
  if (!AHardwareBuffer_sendHandleToUnixSocket(b, s[0])) {
    char data[1024];
    union {
      char room[CMSG_SPACE(16 * sizeof(int))];
      struct cmsghdr align;
    } c;
    struct iovec io = {data, sizeof data};
    struct msghdr m = {.msg_iov = &io, .msg_iovlen = 1, .msg_control = c.room, .msg_controllen = sizeof c.room};
    if (recvmsg(s[1], &m, 0) > 0)
      for (struct cmsghdr *h = CMSG_FIRSTHDR(&m); h; h = CMSG_NXTHDR(&m, h))
        if (h->cmsg_level == SOL_SOCKET && h->cmsg_type == SCM_RIGHTS) {
          int n = (int)((h->cmsg_len - CMSG_LEN(0)) / sizeof(int)), f[16];
          memcpy(f, CMSG_DATA(h), (size_t)n * sizeof(int));
          for (int i = 0; i < n; i++)
            if (fd < 0) fd = f[i];
            else close(f[i]);
        }
  }
  close(s[0]), close(s[1]);
  return fd;
}

static int shared(Qnn_ContextHandle_t cx, npu_part *p, int turn, Qnn_Tensor_t *t, uint32_t id, const char *name, Qnn_TensorType_t type) {
  AHardwareBuffer **b = &p->mem[turn];
  uint32_t *dims = malloc(4 * sizeof *dims);
  if (!dims) return no("no memory", 0);
  dims[0] = 1, dims[1] = (uint32_t)p->h, dims[2] = (uint32_t)p->w, dims[3] = (uint32_t)p->c;
  uint32_t size = (dims[1] * dims[2] * dims[3] + 4095) & ~4095u;
  AHardwareBuffer_Desc d = {.width = size, .height = 1, .layers = 1, .format = AHARDWAREBUFFER_FORMAT_BLOB,
                            .usage = AHARDWAREBUFFER_USAGE_GPU_DATA_BUFFER | AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN};
  if (AHardwareBuffer_allocate(&d, b)) return free(dims), no("no shared memory", size);
  int fd = fd_of(*b);
  if (fd < 0) return free(dims), no("the shared memory has no descriptor", 0);
  *t = (Qnn_Tensor_t)QNN_TENSOR_INIT;
  t->version = QNN_TENSOR_VERSION_1;
  t->v1 = (Qnn_TensorV1_t)QNN_TENSOR_V1_INIT;
  t->v1.id = id, t->v1.name = name, t->v1.type = type, t->v1.dataType = QNN_DATATYPE_UFIXED_POINT_8, t->v1.rank = 4, t->v1.dimensions = dims;
  t->v1.quantizeParams = (Qnn_QuantizeParams_t){QNN_DEFINITION_DEFINED, QNN_QUANTIZATION_ENCODING_SCALE_OFFSET, .scaleOffsetEncoding = {p->scale, -p->zero}};
  Qnn_MemDescriptor_t md = {.memShape = {4, dims, NULL}, .dataType = QNN_DATATYPE_UFIXED_POINT_8, .memType = QNN_MEM_TYPE_ION, .ionInfo = {fd}};
  Qnn_MemHandle_t mh;
  Qnn_ErrorHandle_t e = q.memRegister(cx, &md, 1, &mh);
  if (e) return no("the NPU does not take the shared memory", e & 0xffff);
  t->v1.memType = QNN_TENSORMEMTYPE_MEMHANDLE;
  t->v1.memHandle = mh;
  return 1;
}

static QnnHtpDevice_PerfInfrastructure_t *perf;
static uint32_t perf_id;
// Its clocks: without this it wakes slowly and works at a low one (3.3 ms instead of 1.5)
void npu_clock(int on) {
  if (!perf) return;
  const char *c = getenv("FN_NPU_CORNER");  // a test: 0x20 ... 0xa0
  int lv = c ? (int)strtol(c, NULL, 0) : DCVS_VOLTAGE_VCORNER_TURBO, lo = on ? lv : DCVS_VOLTAGE_VCORNER_MIN_VOLTAGE_CORNER;
  if (!on) lv = lo;
  QnnHtpPerfInfrastructure_PowerConfig_t pc = {.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_DCVS_V3};
  pc.dcvsV3Config = (QnnHtpPerfInfrastructure_DcvsV3_t){.contextId = perf_id, .setDcvsEnable = 1, .dcvsEnable = !on,
      .powerMode = on ? QNN_HTP_PERF_INFRASTRUCTURE_POWERMODE_PERFORMANCE_MODE : QNN_HTP_PERF_INFRASTRUCTURE_POWERMODE_POWER_SAVER_MODE,
      .setSleepLatency = 1, .sleepLatency = on ? 100 : 2000, .setBusParams = 1, .busVoltageCornerMin = lo, .busVoltageCornerTarget = lv, .busVoltageCornerMax = lv,
      .setCoreParams = 1, .coreVoltageCornerMin = lo, .coreVoltageCornerTarget = lv, .coreVoltageCornerMax = lv};
  const QnnHtpPerfInfrastructure_PowerConfig_t *pcs[] = {&pc, NULL};
  if (perf->setPowerConfig(perf_id, pcs)) npu_log("its clocks are not ours to set");
}

// Which NPU this phone has (68 ... 81) and its own quick memory, bytes: the chip tells through its driver. 0: not known
static uint32_t dsp_told(void *driver, uint32_t what) {
  struct {
    uint32_t domain, what, answer;
  } ask = {3, what, 0};  // 3: the NPU; 4: the memory, 6: the version
  int (*control)(uint32_t, void *, uint32_t) = driver ? (int (*)(uint32_t, void *, uint32_t))dlsym(driver, "remote_handle_control") : NULL;
  return !control || control(2 /* DSPRPC_GET_DSP_INFO */, &ask, sizeof ask) ? 0 : ask.answer;
}
static uint32_t version_of(uint32_t told) { return (told >> 4 & 15) * 10 + (told & 15); }  // 0x8c79: 79

static int begin(void) {
  char dir[400], path[500];
  if (!here(dir, sizeof dir)) return no("no folder of libraries", 0);
  snprintf(path, sizeof path, "%s;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/vendor/dsp", dir);
  setenv("ADSP_LIBRARY_PATH", path, 1);
  // It opens its parts by their names alone: they are found when they are loaded already
  void *driver = dlopen("libcdsprpc.so", RTLD_NOW);
  if (!driver) driver = dlopen("/vendor/lib64/libcdsprpc.so", RTLD_NOW);
  if (!driver) {
    npu_log("%s", dlerror());
    return no("no way to an NPU of Qualcomm's", 0);
  }
  uint32_t version = version_of(dsp_told(driver, 6)), room = dsp_told(driver, 4) >> 20;
  npu_log("version %u, %u MB of its own", version, room);
  if (!version) return no("the NPU does not tell its version", 0);
  snprintf(why, sizeof why, "version %u, %u MB of its own", version, room);  // kept when all goes well
  // The network made for this version: with 8 MB of its own memory, or with 4 for the smaller chips. Not libraries: only so named files
  // are unpacked beside them
  FILE *f = NULL;
  for (int mb = 8; mb >= 4 && !f; mb -= 4) {
    if (room && room < (uint32_t)mb) continue;
    snprintf(path, sizeof path, "%s/libfnnet%um%d.so", dir, version, mb);
    f = fopen(path, "rb");
  }
  if (!f) return no("no network for this version of the NPU", version);
  head h;
  void *blob = NULL;
  int ok = fread(&h, offsetof(head, t), 1, f) == 1 && !memcmp(h.magic, "FNC2", 4) && h.n > 0 && h.n <= 4 && fread(h.t, sizeof h.t[0], (size_t)h.n, f) == (size_t)h.n &&
           h.size > 0 && (blob = malloc((size_t)h.size)) && fread(blob, 1, (size_t)h.size, f) == (size_t)h.size;
  fclose(f);
  if (!ok) return free(blob), no("the network's file is broken", 0);
  snprintf(path, sizeof path, "%s/libQnnHtpV%uStub.so", dir, version);
  if (!dlopen(path, RTLD_NOW)) npu_log("%s", dlerror());
  snprintf(path, sizeof path, "%s/libQnnHtp.so", dir);
  void *lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
  __typeof__(&QnnInterface_getProviders) get = lib ? (__typeof__(&QnnInterface_getProviders))dlsym(lib, "QnnInterface_getProviders") : NULL;
  const QnnInterface_t **pr;
  uint32_t np = 0;
  if (!get) npu_log("%s", dlerror());
  if (!get || get(&pr, &np) || !np) return free(blob), no("no NPU library", np);
  q = pr[0]->QNN_INTERFACE_VER_NAME;
  Qnn_BackendHandle_t be;
  Qnn_DeviceHandle_t dev;
  Qnn_ContextHandle_t cx;
  Qnn_ErrorHandle_t e;
  if ((e = q.backendCreate(NULL, NULL, &be))) return free(blob), no("the NPU's library does not start", e & 0xffff);
  if ((e = q.deviceCreate(NULL, NULL, &dev))) return free(blob), no("no NPU here", e & 0xffff);
  e = q.contextCreateFromBinary(be, dev, NULL, blob, (Qnn_ContextBinarySize_t)h.size, &cx, NULL);
  free(blob);
  if (e) return no("the network is not for this NPU", e & 0xffff);
  if ((e = q.graphRetrieve(cx, "g", &graph))) return no("the network is not in its file", e & 0xffff);
  QnnDevice_Infrastructure_t inf = NULL;
  if (!q.deviceGetInfrastructure(&inf) && inf) {
    perf = &((QnnHtpDevice_Infrastructure_t *)inf)->perfInfra;
    if (perf->createPowerConfigId(0, 0, &perf_id)) perf = NULL;
  }
  npu_clock(1);
  static const char *const names[4] = {"a", "b", "c", "d"};
  memcpy(net.gain, h.gain, sizeof net.gain);
  for (int i = 0; i < h.n; i++) {
    int o = h.t[i].out, k = o ? net.nout : net.nin;
    if (k == 2) return no("the network's file is broken", 0);
    npu_part *p = o ? &net.out[k] : &net.in[k];
    *p = (npu_part){.h = h.t[i].h, .w = h.t[i].w, .c = h.t[i].c, .scale = h.t[i].scale, .zero = h.t[i].zero};
    for (int t = 0; t < 2; t++)
      if (!shared(cx, p, t, o ? &out[t][k] : &in[t][k], (uint32_t)h.t[i].id, names[i], o ? QNN_TENSOR_TYPE_APP_READ : QNN_TENSOR_TYPE_APP_WRITE)) return 0;
    if (o) net.nout++;
    else net.nin++;
  }
  return 1;
}

int npu_run(int turn, double *ms) {
  struct timespec a, b;
  clock_gettime(CLOCK_MONOTONIC, &a);
  Qnn_ErrorHandle_t e = q.graphExecute(graph, in[turn], (uint32_t)net.nin, out[turn], (uint32_t)net.nout, NULL, NULL);
  clock_gettime(CLOCK_MONOTONIC, &b);
  *ms = (double)(b.tv_sec - a.tv_sec) * 1e3 + (double)(b.tv_nsec - a.tv_nsec) / 1e6;
  if (e) no("the NPU failed", e & 0xffff);
  return !e;
}

static void *starter(void *arg) {
  (void)arg;
  if (!begin()) return NULL;
  // Older chips may be too slow for it: then the frames would come late, the light kind is better. The best of a few: it has just woken
  double ms, best = 1e9;
  for (int i = 0; i < 8; i++) {
    if (!npu_run(i & 1, &ms)) return NULL;
    if (ms < best) best = ms;
  }
  if (best > SLOW) return npu_clock(0), no("the NPU is too slow for it, ms", (unsigned long)(best + 0.5)), NULL;
  snprintf(why + strlen(why), sizeof why - strlen(why), ", %dx%d in %.1f ms", net.in[0].w, net.in[0].h, best);
  npu_log("ready: %s", why);
  atomic_store(&state, 1);
  return NULL;
}

void npu_start(void) {
  static int once;
  if (once++) return;
  pthread_t t;
  if (pthread_create(&t, NULL, starter, NULL)) return (void)no("no thread", 0);
  pthread_setname_np(t, "fnative-npu");
  pthread_detach(t);
}
const npu_net *npu_get(void) { return atomic_load(&state) == 1 ? &net : NULL; }
const char *npu_why(void) { return why; }
#else  // built without Qualcomm's headers
void npu_start(void) {}
const npu_net *npu_get(void) { return NULL; }
int npu_run(int turn, double *ms) { return (void)turn, *ms = 0, 0; }
void npu_clock(int on) { (void)on; }
const char *npu_why(void) { return "this build is without it"; }
#endif
