# For release builds (not with -PnoShrink). Unused code is removed; nothing is renamed, so the Activity log,
# crash reports and stack traces read the same as in an unshrunk build.
-dontobfuscate

# The picture check's library is called from its own native code, by name: R8 can't see that and would take parts of it out.
-keep class ai.onnxruntime.** { *; }
