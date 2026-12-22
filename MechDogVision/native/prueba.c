#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "tflite_c.h"
static double ms(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec*1e3+t.tv_nsec/1e6;}
int main(int c,char**v){
  FILE*f=fopen(v[1],"rb");fseek(f,0,SEEK_END);long n=ftell(f);rewind(f);void*b=malloc(n);fread(b,1,n,f);fclose(f);
  TfLiteModel*m=TfLiteModelCreate(b,n); if(!m){printf("modelo NULL\n");return 1;}
  for(int k=2;k<c;k++){int th=atoi(v[k]+1); char modo=v[k][0];
    TfLiteInterpreterOptions*o=TfLiteInterpreterOptionsCreate();TfLiteInterpreterOptionsSetNumThreads(o,th);
    TfLiteDelegate*d=0;
    if(modo=='x'){XnnOpciones xo=TfLiteXNNPackDelegateOptionsDefault(); xo.num_threads=th; d=TfLiteXNNPackDelegateCreate(&xo); TfLiteInterpreterOptionsAddDelegate(o,d);}
    TfLiteInterpreter*it=TfLiteInterpreterCreate(m,o); if(!it){printf("interp NULL\n");continue;}
    int st=TfLiteInterpreterAllocateTensors(it);
    TfLiteTensor*in=TfLiteInterpreterGetInputTensor(it,0); float*x=TfLiteTensorData(in); size_t ni=TfLiteTensorByteSize(in)/4;
    for(size_t i=0;i<ni;i++)x[i]=(i%97)/97.f;
    int si=0; for(int i=0;i<3;i++)si|=TfLiteInterpreterInvoke(it);
    double t=ms();for(int i=0;i<15;i++)si|=TfLiteInterpreterInvoke(it);
    double r=(ms()-t)/15;
    const TfLiteTensor*out=TfLiteInterpreterGetOutputTensor(it,0); const float*y=TfLiteTensorData(out); double s=0; size_t no=TfLiteTensorByteSize(out)/4; for(size_t i=0;i<no;i++)s+=y[i];
    printf("modo=%c hilos=%d alloc=%d invoke=%d ms=%.1f suma_salida=%.3f\n",modo,th,st,si,r,s);fflush(stdout);
    TfLiteInterpreterDelete(it);TfLiteInterpreterOptionsDelete(o); if(d)TfLiteXNNPackDelegateDelete(d);}
  return 0;}
