// Puente JNI: corre el modelo con la API C de LiteRT y XNNPACK multihilo.
// Desde Java/Kotlin, LiteRT aplica XNNPACK con un solo hilo en este teléfono (medido: 121 ms a 416 px);
// creando el delegado aquí con num_threads=6 baja a ~27 ms.
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include "tflite_c.h"

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "MechDogIA", __VA_ARGS__)

typedef struct {
    void* datos;
    TfLiteModel* modelo;
    TfLiteInterpreterOptions* opciones;
    TfLiteDelegate* xnn;
    TfLiteInterpreter* interp;
} Motor;

JNIEXPORT jlong JNICALL
Java_mx_mexinlabs_mechdogvision_MotorNativo_crear(JNIEnv* env, jclass cls, jobject buf, jint hilos) {
    jlong n = (*env)->GetDirectBufferCapacity(env, buf);
    void* src = (*env)->GetDirectBufferAddress(env, buf);
    if (!src || n <= 0) return 0;
    Motor* m = calloc(1, sizeof(Motor));
    m->datos = malloc(n);
    memcpy(m->datos, src, n);  // el modelo debe vivir mientras exista el intérprete
    m->modelo = TfLiteModelCreate(m->datos, n);
    if (!m->modelo) { LOG("modelo inválido"); return 0; }
    m->opciones = TfLiteInterpreterOptionsCreate();
    TfLiteInterpreterOptionsSetNumThreads(m->opciones, hilos);
    XnnOpciones xo = TfLiteXNNPackDelegateOptionsDefault();
    xo.num_threads = hilos;
    m->xnn = TfLiteXNNPackDelegateCreate(&xo);
    if (m->xnn) TfLiteInterpreterOptionsAddDelegate(m->opciones, m->xnn);
    m->interp = TfLiteInterpreterCreate(m->modelo, m->opciones);
    if (!m->interp || TfLiteInterpreterAllocateTensors(m->interp) != 0) { LOG("no se pudo crear el intérprete"); return 0; }
    LOG("motor listo: %d hilos, xnnpack=%s", hilos, m->xnn ? "sí" : "no");
    return (jlong)(intptr_t)m;
}

/** dim = índice de dimensión; tensor 0 = entrada, 1 = salida. */
JNIEXPORT jint JNICALL
Java_mx_mexinlabs_mechdogvision_MotorNativo_dimension(JNIEnv* env, jclass cls, jlong h, jint tensor, jint dim) {
    Motor* m = (Motor*)(intptr_t)h;
    const TfLiteTensor* t = tensor == 0 ? TfLiteInterpreterGetInputTensor(m->interp, 0)
                                       : TfLiteInterpreterGetOutputTensor(m->interp, 0);
    return dim < TfLiteTensorNumDims(t) ? TfLiteTensorDim(t, dim) : -1;
}

/** entrada y salida: ByteBuffers directos en orden nativo. Devuelve 0 si todo bien. */
JNIEXPORT jint JNICALL
Java_mx_mexinlabs_mechdogvision_MotorNativo_inferir(JNIEnv* env, jclass cls, jlong h, jobject entrada, jobject salida) {
    Motor* m = (Motor*)(intptr_t)h;
    TfLiteTensor* ti = TfLiteInterpreterGetInputTensor(m->interp, 0);
    const TfLiteTensor* to = TfLiteInterpreterGetOutputTensor(m->interp, 0);
    size_t ni = TfLiteTensorByteSize(ti), no = TfLiteTensorByteSize(to);
    if ((size_t)(*env)->GetDirectBufferCapacity(env, entrada) < ni ||
        (size_t)(*env)->GetDirectBufferCapacity(env, salida) < no) return -2;
    memcpy(TfLiteTensorData(ti), (*env)->GetDirectBufferAddress(env, entrada), ni);
    int st = TfLiteInterpreterInvoke(m->interp);
    memcpy((*env)->GetDirectBufferAddress(env, salida), TfLiteTensorData(to), no);
    return st;
}

JNIEXPORT void JNICALL
Java_mx_mexinlabs_mechdogvision_MotorNativo_cerrar(JNIEnv* env, jclass cls, jlong h) {
    Motor* m = (Motor*)(intptr_t)h;
    if (!m) return;
    if (m->interp) TfLiteInterpreterDelete(m->interp);
    if (m->opciones) TfLiteInterpreterOptionsDelete(m->opciones);
    if (m->xnn) TfLiteXNNPackDelegateDelete(m->xnn);
    if (m->modelo) TfLiteModelDelete(m->modelo);
    free(m->datos);
    free(m);
}
