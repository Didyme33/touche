# sherpa-onnx : le code natif lit les champs des configs et construit les résultats par JNI.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Bergamot : fonctions natives liées par leur nom (com.didyme.verbatim.engine.Bergamot).
-keep class com.didyme.verbatim.engine.Bergamot { *; }
# LiteRT-LM (reformulation) : classes lues par le code natif.
-keep class com.google.ai.edge.litertlm.** { *; }
# Couche de prêt de Réserve : fonctions natives et rappel open() appelés par leur nom.
-keep class com.didyme.reserve.client.ReserveFs { *; }

# LiteRT 2.x : la livraison de modèles par le Play Store (AiPackModelProvider), exclue, n'est jamais appelée.
-dontwarn com.google.android.play.**
-dontwarn com.google.android.gms.**
