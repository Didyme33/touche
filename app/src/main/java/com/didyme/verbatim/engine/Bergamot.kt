package com.didyme.verbatim.engine

/**
 * Accès natif à Bergamot (libbergamot-jni.so, compilée pour Verbatim). Le nom complet de cette
 * classe est celui que la bibliothèque attend pour ses fonctions JNI : il ne doit pas changer.
 * Appels bloquants, toujours depuis le même fil.
 */
object Bergamot {
    init { System.loadLibrary("bergamot-jni") }

    @JvmStatic external fun nativeService(cacheSize: Int): Long
    @JvmStatic external fun nativeLoad(yaml: String): Long
    @JvmStatic external fun nativeFree(model: Long)
    @JvmStatic external fun nativeTranslate(service: Long, model: Long, texts: Array<String>): Array<String>
    @JvmStatic external fun nativePivot(service: Long, first: Long, second: Long, texts: Array<String>): Array<String>
}
