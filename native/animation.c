// Convert a local animated WebP to a seekable, lossless APNG for the media subprocess.
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <zlib.h>
#include <webp/demux.h>

static void put32(uint8_t *p, uint32_t n) {
    p[0]=n>>24; p[1]=n>>16; p[2]=n>>8; p[3]=n;
}

static int chunk(FILE *out, const char *tag, const uint8_t *data, uint32_t size) {
    uint8_t tmp[4];
    put32(tmp,size);
    if (fwrite(tmp,1,4,out)!=4 || fwrite(tag,1,4,out)!=4) return 0;
    uLong sum=crc32(0,(const Bytef *)tag,4);
    if (size) {
        if(fwrite(data,1,size,out)!=size) return 0;
        sum=crc32(sum,data,size);
    }
    put32(tmp,sum);
    return fwrite(tmp,1,4,out)==4;
}

int main(int argc, char **argv) {
    if(argc!=3) return 1;
    FILE *in=fopen(argv[1],"rb");
    if(!in || fseek(in,0,SEEK_END)) return 1;
    long total=ftell(in);
    if(total<=0 || total>192*1024*1024) return 1;
    rewind(in);
    uint8_t *bytes=malloc(total);
    if(!bytes || fread(bytes,1,total,in)!=(size_t)total) return 1;
    fclose(in);
    WebPData data={bytes,total};
    WebPAnimDecoder *decoder=WebPAnimDecoderNew(&data,NULL);
    WebPAnimInfo info;
    if(!decoder || !WebPAnimDecoderGetInfo(decoder,&info)) return 1;
    uint32_t w=info.canvas_width,h=info.canvas_height;
    if(!w || !h || (uint64_t)w*h>16000000 || info.frame_count>20000) return 1;
    uint32_t stride=4*w+1;
    uLong rawSize=stride*h, capacity=compressBound(rawSize);
    uint8_t *raw=malloc(rawSize), *buf=malloc(capacity+4);
    FILE *out=fopen(argv[2],"wb");
    if(!out || !raw || !buf) return 1;
    fwrite("\x89PNG\r\n\x1a\n",1,8,out);
    uint8_t head[13]={0}, ctl[8]={0}, frame[26]={0};
    put32(head,w); put32(head+4,h); head[8]=8; head[9]=6;
    put32(ctl,info.frame_count); put32(ctl+4,info.loop_count);
    if(!chunk(out,"IHDR",head,13) || !chunk(out,"acTL",ctl,8))return 1;
    put32(frame+4,w); put32(frame+8,h);
    uint32_t seq=0;
    int last=0;
    for(uint32_t i=0;i<info.frame_count;i++){
        uint8_t *pixels;
        int time;
        if(!WebPAnimDecoderGetNext(decoder,&pixels,&time) || time<last) return 1;
        int ms=time-last;
        if(ms<1)ms=10;
        if(ms>65535)ms=65535;
        last=time;
        put32(frame,seq++);
        frame[20]=ms>>8; frame[21]=ms; frame[22]=3; frame[23]=232;
        if(!chunk(out,"fcTL",frame,26))return 1;
        for(uint32_t y=0;y<h;y++) {
            raw[y*stride]=0;
            memcpy(raw+y*stride+1,pixels+4*y*w,4*w);
        }
        uLong n=capacity;
        if(compress2(buf+4,&n,raw,rawSize,Z_BEST_SPEED)!=Z_OK) return 1;
        if(i)put32(buf,seq++);
        if(!(i?chunk(out,"fdAT",buf,n+4):chunk(out,"IDAT",buf+4,n)))return 1;
        if(ftell(out)>1024*1024*1024 || ferror(out))return 1;
    }
    WebPAnimDecoderDelete(decoder);
    free(raw); free(buf); free(bytes);
    return !chunk(out,"IEND",NULL,0) || fclose(out);
}
