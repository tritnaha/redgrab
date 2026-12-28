// Times one look with the runtime's Android library itself: android <model.onnx> <pixels> <threads> <1: threads stay awake during a look> <runs>
#include "onnxruntime_c_api.h"
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
static const OrtApi *o;
static void must(OrtStatus *s) { if (s) { printf("%s\n", o->GetErrorMessage(s)); exit(1); } }
static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }
static int less(const void *a, const void *b) { double x = *(const double *)a, y = *(const double *)b; return x < y ? -1 : x > y; }
int main(int n, char **a) {
  if (n < 6) return 2;
  o = OrtGetApiBase()->GetApi(ORT_API_VERSION);
  int px = atoi(a[2]), runs = atoi(a[5]);
  OrtEnv *env; must(o->CreateEnv(ORT_LOGGING_LEVEL_ERROR, "t", &env));
  OrtSessionOptions *so; must(o->CreateSessionOptions(&so));
  must(o->SetIntraOpNumThreads(so, atoi(a[3])));
  must(o->AddSessionConfigEntry(so, "session.intra_op.allow_spinning", a[4]));
  must(o->AddSessionConfigEntry(so, "session.force_spinning_stop", a[4]));
  OrtSession *s; must(o->CreateSession(env, a[1], so, &s));
  OrtMemoryInfo *mi; must(o->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &mi));
  size_t many = 3u * px * px; float *x = malloc(many * 4);
  for (size_t i = 0; i < many; i++) x[i] = (float)((i * 2654435761u >> 7) % 4001) / 1000 - 2;
  int64_t dims[] = {1, 3, px, px}; OrtValue *in; must(o->CreateTensorWithDataAsOrtValue(mi, x, many * 4, dims, 4, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &in));
  const char *from[] = {"image"}, *to[] = {"image_embeddings"}; double *took = malloc(sizeof(double) * runs);
  for (int i = -3; i < runs; i++) {
    OrtValue *out = NULL; double t = now(); must(o->Run(s, NULL, from, (const OrtValue *const *)&in, 1, to, 1, &out)); if (i >= 0) took[i] = now() - t;
    if (i == 0) { float *y; must(o->GetTensorMutableData(out, (void **)&y)); printf("first numbers %.4f %.4f %.4f  ", y[0], y[1], y[2]); }
    o->ReleaseValue(out);
  }
  qsort(took, runs, sizeof(double), less); printf("%s threads%s: %.0f ms (least %.0f)\n", a[3], a[4][0] == '1' ? ", awake during a look" : "", took[runs / 2], took[0]);
  return 0;
}
