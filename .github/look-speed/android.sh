#!/data/data/com.termux/files/usr/bin/bash
# In a container with Android's own C library (Termux): the same models with the library the app has, not Linux's. For measuring only.
set -e
cd /work
command -v clang > /dev/null || (yes | pkg install -y clang) > $HOME/pkg.log 2>&1 || { tail -5 $HOME/pkg.log; exit 1; }
lib=aar/jni/arm64-v8a
# (Android's log library isn't in the container; the runtime only writes to it.)
if [ ! -e /system/lib64/liblog.so ]; then echo 'int __android_log_print(int p, const char*t, const char*f, ...){return 0;} int __android_log_write(int p,const char*t,const char*m){return 0;} int __android_log_vprint(int p,const char*t,const char*f,void*v){return 0;} void __android_log_assert(const char*c,const char*t,const char*f,...){__builtin_trap();}' > $HOME/log.c; clang -shared -o $HOME/liblog.so $HOME/log.c; fi
clang -O2 -Iaar/headers -o $HOME/look android.c -L$lib -lonnxruntime -L$HOME -llog
for m in models/*.onnx; do
  px=224; case "$m" in *160*) px=160;; *192*) px=192;; esac
  for how in "1 0" "2 0" "4 0" "4 1"; do printf '%s: ' "$(basename "$m" .onnx)"; LD_LIBRARY_PATH=$lib:$HOME $HOME/look "$m" $px $how 12; done
done
