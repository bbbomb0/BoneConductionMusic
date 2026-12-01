/* Conservative AArch64 data-flow contract for the vendor STOP socket.
 * Inspired by A2HHook_v2's bounded ELF/PLT discovery, independently implemented.
 * No ROM version, function offset, process-memory read, or write is used.
 * A changed compiler layout is rejected until the matrix is extended.
 */
#include "haptic_stop_protocol.h"
#include <stdbool.h>

typedef struct {
    const uint8_t *p, *sym, *str, *plt;
    size_t n, symbols, strings, plt_size;
    uint64_t sections, plt_va;
    uint16_t section_count, dynamic_index;
} view;
typedef struct { const uint8_t *p; uint64_t va; size_t size; } function;
static uint16_t r16(const uint8_t *p) { return (uint16_t)(p[0] | (uint16_t)p[1]<<8); }
static uint32_t r32(const uint8_t *p) { return (uint32_t)r16(p) | (uint32_t)r16(p+2)<<16; }
static uint64_t r64(const uint8_t *p) { return (uint64_t)r32(p) | (uint64_t)r32(p+4)<<32; }
static bool span(size_t n, uint64_t o, uint64_t s) { return o<=n && s<=n-o; }
static const uint8_t *section(const view *v, unsigned i) { return v->p+v->sections+(size_t)i*64; }
static bool equal(const uint8_t *s, size_t n, const char *text) {
    size_t i=0; while(i<n && text[i] && s[i]==(uint8_t)text[i]) ++i;
    return i<n && !s[i] && !text[i];
}
static bool contains(const uint8_t *s, size_t n, const char *text) {
    for(size_t i=0;i<n;++i) if(equal(s+i,n-i,text)) return true;
    return false;
}
static bool init(view *v, const uint8_t *p, size_t n) {
    if(!p || n<64 || n>32u*1024u*1024u || r32(p)!=0x464c457fu || p[4]!=2 || p[5]!=1
       || r16(p+16)!=3 || r16(p+18)!=183 || r16(p+58)!=64) return false;
    v->p=p; v->n=n; v->sections=r64(p+40); v->section_count=r16(p+60);
    v->sym=0;v->str=0;v->plt=0;
    unsigned strings=r16(p+62);
    if(!v->section_count || v->section_count>512 || strings>=v->section_count
       || !span(n,v->sections,(uint64_t)v->section_count*64)) return false;
    const uint8_t *names=section(v,strings);
    if(r32(names+4)!=3 || !span(n,r64(names+24),r64(names+32))) return false;
    const uint8_t *name_data=p+r64(names+24);size_t name_size=(size_t)r64(names+32);
    for(unsigned i=0;i<v->section_count;++i) {
        const uint8_t *s=section(v,i);uint64_t o=r64(s+24),z=r64(s+32);
        if(r32(s+4)==11) {
            unsigned link=r32(s+40);
            if(v->sym || r64(s+56)!=24 || z%24 || z/24>200000 || link>=v->section_count || !span(n,o,z)) return false;
            const uint8_t *t=section(v,link);
            if(r32(t+4)!=3 || !span(n,r64(t+24),r64(t+32))) return false;
            v->sym=p+o;v->symbols=(size_t)z/24;v->str=p+r64(t+24);v->strings=(size_t)r64(t+32);v->dynamic_index=(uint16_t)i;
        }
        uint32_t name=r32(s);
        if(name<name_size && equal(name_data+name,name_size-name,".plt")) {
            if(v->plt || !span(n,o,z) || !(r64(s+8)&4) || z>1024u*1024u) return false;
            v->plt=p+o;v->plt_va=r64(s+16);v->plt_size=(size_t)z;
        }
    }
    return v->sym && v->str && v->plt;
}
static size_t symbol(const view *v, const char *name) {
    size_t found=0;
    for(size_t i=1;i<v->symbols;++i) {
        uint32_t at=r32(v->sym+i*24);
        if(at<v->strings && equal(v->str+at,v->strings-at,name)) { if(found) return 0; found=i; }
    }
    return found;
}
static function body(const view *v, const char *name) {
    function f={0,0,0};size_t i=symbol(v,name);if(!i) return f;
    const uint8_t *s=v->sym+i*24;unsigned si=r16(s+6);uint64_t va=r64(s+8),z=r64(s+16);
    if((s[4]&15)!=2 || !si || si>=v->section_count || !z || z>65536 || z%4) return f;
    const uint8_t *h=section(v,si);uint64_t base=r64(h+16),len=r64(h+32),off=r64(h+24);
    if(!(r64(h+8)&4) || r32(h+4)!=1 || va<base || va-base>len || z>len-(va-base)
       || !span(v->n,off,len)) return f;
    f.p=v->p+off+(va-base);f.va=va;f.size=(size_t)z;return f;
}
static int64_t sext(uint64_t x,unsigned bits) { return (x&(1ull<<(bits-1)))?(int64_t)(x-(1ull<<bits)):(int64_t)x; }
static uint64_t branch(uint64_t pc,uint32_t w) { return (uint64_t)((int64_t)pc+sext(w&0x03ffffffu,26)*4); }
static uint64_t plt(const view *v, const char *name) {
    size_t index=symbol(v,name);uint64_t got=0,found=0;if(!index)return 0;
    for(unsigned s=0;s<v->section_count;++s) {
        const uint8_t *h=section(v,s);uint64_t o=r64(h+24),z=r64(h+32);
        if(r32(h+4)!=4 || r32(h+40)!=v->dynamic_index)continue;
        if(r64(h+56)!=24 || z%24 || !span(v->n,o,z))return 0;
        for(uint64_t i=0;i<z;i+=24) {
            const uint8_t *a=v->p+o+i;uint64_t info=r64(a+8);
            if((info>>32)==index && (uint32_t)info==1026) {if(got)return 0;got=r64(a);}
        }
    }
    if(!got)return 0;
    for(size_t i=0;i+16<=v->plt_size;i+=4) {
        const uint8_t *p=v->plt+i;uint32_t a=r32(p),l=r32(p+4),d=r32(p+8);
        if((a&0x9f00001fu)!=0x90000010u || (l&0xffc003ffu)!=0xf9400211u
           || (d&0xffc003ffu)!=0x91000210u || r32(p+12)!=0xd61f0220u)continue;
        uint64_t imm=((a>>5)&0x7ffffu)*4ull+((a>>29)&3);
        uint64_t page=(uint64_t)((int64_t)((v->plt_va+i)&~4095ull)+sext(imm,21)*4096);
        uint64_t load=page+((l>>10)&4095)*8ull,add=page+((d>>10)&4095);
        if(load==got && add==got){if(found)return 0;found=v->plt_va+i;}
    }
    return found;
}
static uint32_t word(function f,size_t i) { return i<f.size/4?r32(f.p+i*4):0; }
static bool call(function f,size_t i,uint64_t va) { uint32_t w=word(f,i);return va && (w&0xfc000000u)==0x94000000u && branch(f.va+i*4,w)==va; }
static bool compare(uint32_t w,unsigned reg,unsigned imm) {
    return (w&0xffc0001fu)==0x7100001fu && ((w>>5)&31)==reg && ((w>>10)&4095)==imm;
}
static const char handler_name[]="_ZN23VibratorHalSocketServer24audio_handle_client_sockEjiP17audio_agm_ext_con";
static const char callback_name[]="_ZN7android22AudioALSAStreamManager28noteHapticStreamStatusChangeEb";
int haptic_stop_protocol_probe(const uint8_t *data,size_t size,haptic_stop_evidence *out) {
    if(!out)return 0;
    out->handler_va=out->callback_va=0;out->packet_bytes=out->opcode=out->status_byte=out->ack_bytes=out->status_field=0;
    view v;if(!init(&v,data,size))return 0;
    function h=body(&v,handler_name),b=body(&v,callback_name);
    function server=body(&v,"_ZN23VibratorHalSocketServer26audio_agm_con_thread_startEv");
    if(!h.p || !b.p || !server.p || !contains(data,size,"vibrator_audio_socket_0"))return 0;
    uint64_t read=plt(&v,"read"),write=plt(&v,"write"),cb=plt(&v,callback_name);
    uint64_t update=plt(&v,"_ZN7android22AudioALSAStreamManager13updateA2HModeEv");
    if(!read || !write || !cb || !update)return 0;
    size_t receive=0,dispatch=0,ack=0;unsigned base=0,fd=0,state=32,field=0;bool stored=false;
    for(size_t i=0;i+3<h.size/4;++i) {
        uint32_t a=word(h,i),m=word(h,i+1);
        if((a&0xffc003ffu)==0x910003e1u && (m&0xffe0ffffu)==0x2a0003e0u
           && word(h,i+2)==0x52800902u && call(h,i+3,read)) {
            if(receive)return 0;receive=i+4;base=(a>>10)&4095;fd=(m>>16)&31;
        }
    }
    if(!receive || base>256)return 0;
    for(size_t i=receive;i<h.size/4;++i) {
        uint32_t w=word(h,i);
        if((w&0xffc003e0u)==0x394003e0u && ((w>>10)&4095)==base+8) {if(state!=32)return 0;state=w&31;}
        if(i+6>=h.size/4 || state==32)continue;
        unsigned op=w&31;uint32_t skip=word(h,i+2);
        uint64_t skipva=(uint64_t)((int64_t)(h.va+(i+2)*4)+sext((skip>>5)&0x7ffffu,19)*4);
        if((w&0xffc003e0u)==0xb94003e0u && ((w>>10)&4095)*4==base
           && compare(word(h,i+1),op,42) && (skip&0xff00001fu)==0x54000001u
           && skipva>h.va+(i+6)*4 && skipva<h.va+h.size
           && compare(word(h,i+3),state,0) && (word(h,i+4)&0xffe0ffffu)==0xaa0003e0u
           && word(h,i+5)==0x1a9f07e1u && call(h,i+6,cb)) {
            if(dispatch)return 0;dispatch=i+7;
        }
    }
    if(!dispatch)return 0;
    for(size_t i=dispatch;i+5<h.size/4;++i) {
        uint32_t m=word(h,i),a=word(h,i+1),s=word(h,i+4);unsigned reg=m&31;
        unsigned at=(a>>10)&4095;
        if((m&0xffffffe0u)==0x52800020u && (a&0xffc003ffu)==0x910003e1u
           && word(h,i+2)==(0x2a0003e0u|(fd<<16)) && word(h,i+3)==0x52800042u
           && (s&0xffc003e0u)==0x790003e0u && (s&31)==reg && ((s>>10)&4095)*2==at
           && at<base && call(h,i+5,write)) {if(ack)return 0;ack=i+6;}
    }
    if(!ack)return 0;
    for(size_t i=0;i<b.size/4;++i) {
        uint32_t a=word(b,i);if((a&0xffffffe0u)!=0x12000020u)continue;
        unsigned reg=a&31;
        for(size_t j=i+1;j+1<b.size/4;++j) {
            uint32_t s=word(b,j);
            if((s&0xffc0001fu)==(0x39000000u|reg) && call(b,j+1,update)) {
                if(stored)return 0;stored=true;field=(s>>10)&4095;
            }
        }
    }
    if(!stored)return 0;
    out->handler_va=h.va;out->callback_va=b.va;out->packet_bytes=72;out->opcode=42;
    out->status_byte=8;out->ack_bytes=2;out->status_field=field;return 1;
}
