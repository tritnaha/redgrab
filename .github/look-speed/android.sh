#!/data/data/com.termux/files/usr/bin/bash
# In a container with Android's own C library (Termux): the same models with the library the app has, not Linux's. For measuring only.
set -e
cd /work
# (One mirror is now and then half way through an update.)
for from in https://packages-cf.termux.dev https://packages.termux.dev https://grimler.se/termux; do
  command -v clang > /dev/null && break
  echo "deb $from/apt/termux-main stable main" > $PREFIX/etc/apt/sources.list
  (apt-get update && apt-get install -y -o Dpkg::Options::=--force-confnew clang) > $HOME/pkg.log 2>&1 || tail -3 $HOME/pkg.log
done
lib=aar/jni/arm64-v8a
# (Android's log library isn't in the container; the runtime only writes to it.)
if [ ! -e /system/lib64/liblog.so ]; then echo 'int __android_log_print(int p, const char*t, const char*f, ...){return 0;} int __android_log_write(int p,const char*t,const char*m){return 0;} int __android_log_vprint(int p,const char*t,const char*f,void*v){return 0;} void __android_log_assert(const char*c,const char*t,const char*f,...){__builtin_trap();}' > $HOME/log.c; clang -shared -o $HOME/liblog.so $HOME/log.c; fi
clang -O2 -Iaar/headers -o $HOME/look android.c -L$lib -lonnxruntime -L$HOME -llog
for m in models/*.onnx; do
  px=224; case "$m" in *160*) px=160;; *192*) px=192;; esac
  for how in "1 0" "2 0" "4 0" "4 1"; do printf '%s: ' "$(basename "$m" .onnx)"; LD_LIBRARY_PATH=$lib:$HOME $HOME/look "$m" $px $how 12; done
done
