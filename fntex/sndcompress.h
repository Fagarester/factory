#ifndef SNDCOMPRESS_H
#define SNDCOMPRESS_H

/*
 * Ogg Vorbis shrinker (sndcompress.c): src decoded and encoded again into dst with fewer bits.
 * strong 0: ×2 (same rate); 1: ×5 (44.1/48 kHz halved, lower quality).
 */

#define SND_OK           0   /* the smaller file was written to dst */
#define SND_SKIP_FORMAT  1   /* not Ogg Vorbis the decoder reads: keep the original */
#define SND_SKIP_SMALL   2   /* file is tiny: keep the original */
#define SND_SKIP_GAIN    3   /* not 1.3x smaller: keep the original (dst removed) */
/* < 0: error, nothing written */

int snd_ogg_shrink(const char *src, const char *dst, int strong);

#endif
