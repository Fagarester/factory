/*
 * Game sound shrinker ("Сжатие звука игры", SoundCompressor.java): an Ogg Vorbis file decoded and encoded again
 * with fewer bits (libvorbis 1.3.7 / libogg 1.3.5, BSD-3, tools/build-sndcompress.sh). Light ×2: same rate,
 * VBR quality SND_Q_LIGHT. Strong ×5: 44.1/48 kHz halved (half-band low-pass, then every second sample), quality
 * SND_Q_STRONG. Channels stay as they are (the game pans and mixes them itself). The file is written only when it
 * gets at least SND_MIN_GAIN times smaller.
 */
#include "sndcompress.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include <vorbis/vorbisenc.h>
#include <vorbis/vorbisfile.h>

#define SND_Q_LIGHT 0.1f    /* ~70-80 kbit/s stereo 44.1 kHz (the game's files: mostly ~160) */
#define SND_Q_STRONG -0.1f  /* at the halved rate */
#define SND_MIN_GAIN 1.3
#define SND_MIN_FILE 8192
#define TAPS 63              /* the half-band filter of the strong level */

/* the whole file as float, channels interleaved; NULL on error */
static float *decode_all(const char *path, int *pch, long *prate, size_t *pframes) {
    OggVorbis_File vf;
    if (ov_fopen(path, &vf) != 0) return NULL;
    vorbis_info *vi = ov_info(&vf, -1);
    if (!vi || vi->channels < 1 || vi->channels > 8) { ov_clear(&vf); return NULL; }
    int ch = vi->channels;
    long rate = vi->rate;
    size_t cap = 1 << 16, n = 0;
    float *pcm = malloc(cap * ch * sizeof(float));
    int section = 0;
    for (;;) {
        if (!pcm) break;
        float **buf;
        long got = ov_read_float(&vf, &buf, 4096, &section);
        if (got == OV_HOLE) continue;
        if (got <= 0) {
            if (got < 0) { free(pcm); pcm = NULL; }
            break;
        }
        if (ov_info(&vf, -1)->channels != ch) { free(pcm); pcm = NULL; break; }  /* chained, other layout */
        if (n + (size_t)got > cap) {
            while (n + (size_t)got > cap) cap *= 2;
            float *p = realloc(pcm, cap * ch * sizeof(float));
            if (!p) { free(pcm); pcm = NULL; break; }
            pcm = p;
        }
        for (long i = 0; i < got; i++)
            for (int c = 0; c < ch; c++) pcm[(n + i) * ch + c] = buf[c][i];
        n += (size_t)got;
    }
    ov_clear(&vf);
    if (pcm && n == 0) { free(pcm); pcm = NULL; }
    *pch = ch;
    *prate = rate;
    *pframes = n;
    return pcm;
}

/* every second frame after a windowed-sinc low-pass at a quarter of the rate (n frames -> (n + 1) / 2) */
static float *halve(const float *in, size_t n, int ch, size_t *out_n) {
    static float h[TAPS];
    static int made;
    if (!made) {
        const int m = TAPS / 2;
        double sum = 0;
        for (int i = 0; i < TAPS; i++) {
            int k = i - m;
            double sinc = k == 0 ? 0.5 : sin(M_PI * 0.5 * k) / (M_PI * k);
            double win = 0.42 - 0.5 * cos(2 * M_PI * i / (TAPS - 1)) + 0.08 * cos(4 * M_PI * i / (TAPS - 1));
            h[i] = (float)(sinc * win);
            sum += h[i];
        }
        for (int i = 0; i < TAPS; i++) h[i] = (float)(h[i] / sum);
        made = 1;
    }
    size_t on = (n + 1) / 2;
    float *out = malloc(on * ch * sizeof(float));
    if (!out) return NULL;
    const long m = TAPS / 2;
    for (size_t o = 0; o < on; o++) {
        long center = (long)(o * 2);
        for (int c = 0; c < ch; c++) {
            float acc = 0;
            for (int i = 0; i < TAPS; i++) {
                long s = center + i - m;
                if (s < 0) s = 0;  /* the edges: the first / last sample repeated */
                if (s >= (long)n) s = (long)n - 1;
                acc += h[i] * in[(size_t)s * ch + c];
            }
            out[o * ch + c] = acc;
        }
    }
    *out_n = on;
    return out;
}

static int write_pages(FILE *f, ogg_stream_state *os, int flush) {
    ogg_page og;
    while (flush ? ogg_stream_flush(os, &og) : ogg_stream_pageout(os, &og)) {
        if (fwrite(og.header, 1, og.header_len, f) != (size_t)og.header_len) return -1;
        if (fwrite(og.body, 1, og.body_len, f) != (size_t)og.body_len) return -1;
    }
    return 0;
}

static int encode(const char *dst, const float *pcm, size_t n, int ch, long rate, float q) {
    vorbis_info vi;
    vorbis_info_init(&vi);
    if (vorbis_encode_init_vbr(&vi, ch, rate, q) != 0) { vorbis_info_clear(&vi); return -1; }
    vorbis_comment vc;
    vorbis_comment_init(&vc);
    vorbis_dsp_state vd;
    vorbis_block vb;
    vorbis_analysis_init(&vd, &vi);
    vorbis_block_init(&vd, &vb);
    ogg_stream_state os;
    srand((unsigned)time(NULL));
    ogg_stream_init(&os, rand());
    int rc = 0;
    FILE *f = fopen(dst, "wb");
    if (!f) rc = -1;
    if (!rc) {
        ogg_packet h, hc, hb;
        vorbis_analysis_headerout(&vd, &vc, &h, &hc, &hb);
        ogg_stream_packetin(&os, &h);
        ogg_stream_packetin(&os, &hc);
        ogg_stream_packetin(&os, &hb);
        rc = write_pages(f, &os, 1);  /* the audio starts on a page of its own */
    }
    size_t at = 0;
    int eos = 0, ended = 0;
    while (!rc && !eos) {
        if (at < n) {
            size_t chunk = n - at < 4096 ? n - at : 4096;
            float **buf = vorbis_analysis_buffer(&vd, (int)chunk);
            for (size_t i = 0; i < chunk; i++)
                for (int c = 0; c < ch; c++) buf[c][i] = pcm[(at + i) * ch + c];
            vorbis_analysis_wrote(&vd, (int)chunk);
            at += chunk;
        } else if (!ended) {
            vorbis_analysis_wrote(&vd, 0);  /* the end: the encoder gives out the rest, the last packet marked */
            ended = 1;
        } else {
            break;  /* no packet marked as the last (should not be): what is there is written below */
        }
        while (!rc && vorbis_analysis_blockout(&vd, &vb) == 1) {
            vorbis_analysis(&vb, NULL);
            vorbis_bitrate_addblock(&vb);
            ogg_packet op;
            while (!rc && vorbis_bitrate_flushpacket(&vd, &op)) {
                ogg_stream_packetin(&os, &op);
                rc = write_pages(f, &os, 0);
                if (op.e_o_s) eos = 1;
            }
        }
    }
    if (!rc) rc = write_pages(f, &os, 1);
    if (f && fclose(f) != 0) rc = -1;
    if (rc) remove(dst);
    ogg_stream_clear(&os);
    vorbis_block_clear(&vb);
    vorbis_dsp_clear(&vd);
    vorbis_comment_clear(&vc);
    vorbis_info_clear(&vi);
    return rc;
}

int snd_ogg_shrink(const char *src, const char *dst, int strong) {
    FILE *f = fopen(src, "rb");
    if (!f) return -1;
    fseek(f, 0, SEEK_END);
    long size = ftell(f);
    fclose(f);
    if (size < SND_MIN_FILE) return SND_SKIP_SMALL;
    int ch;
    long rate;
    size_t n;
    float *pcm = decode_all(src, &ch, &rate, &n);
    if (!pcm) return SND_SKIP_FORMAT;
    float q = SND_Q_LIGHT;
    if (strong) {
        q = SND_Q_STRONG;
        if (rate >= 32000) {
            size_t hn;
            float *h = halve(pcm, n, ch, &hn);
            free(pcm);
            if (!h) return -1;
            pcm = h;
            n = hn;
            rate /= 2;
        }
    }
    int rc = encode(dst, pcm, n, ch, rate, q);
    free(pcm);
    if (rc) return -1;
    f = fopen(dst, "rb");
    if (!f) return -1;
    fseek(f, 0, SEEK_END);
    long out = ftell(f);
    fclose(f);
    if (out <= 0 || (double)size < (double)out * SND_MIN_GAIN) {
        remove(dst);
        return SND_SKIP_GAIN;
    }
    return SND_OK;
}
