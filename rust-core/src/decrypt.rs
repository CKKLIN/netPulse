/// ISAAC-64 PRNG + WeChat Channels (视频号) 128 KB header XOR decryption.

const ENCRYPTED_HEADER_LEN: usize = 131_072; // 128 KB
const RAND_SIZ: usize = 256;
const GOLDEN_RATIO: u64 = 0x9e37_79b9_7f4a_7c13;

pub struct Isaac64 {
    randcnt: usize,
    randrsl: [u64; RAND_SIZ],
    mm: [u64; RAND_SIZ],
    aa: u64,
    bb: u64,
    cc: u64,
}

impl Isaac64 {
    pub fn new(seed: u64) -> Self {
        let mut ctx = Self {
            randcnt: 0,
            randrsl: [0u64; RAND_SIZ],
            mm: [0u64; RAND_SIZ],
            aa: 0,
            bb: 0,
            cc: 0,
        };
        ctx.randrsl[0] = seed;
        ctx.randinit();
        ctx
    }

    #[inline]
    fn ind(mm: &[u64; RAND_SIZ], x: u64) -> u64 {
        mm[((x >> 3) as usize) & (RAND_SIZ - 1)]
    }

    #[allow(clippy::too_many_arguments)]
    #[inline]
    fn mix(
        a: &mut u64,
        b: &mut u64,
        c: &mut u64,
        d: &mut u64,
        e: &mut u64,
        f: &mut u64,
        g: &mut u64,
        h: &mut u64,
    ) {
        *a = a.wrapping_sub(*e);
        *f ^= *h >> 9;
        *h = h.wrapping_add(*a);
        *b = b.wrapping_sub(*f);
        *g ^= *a << 9;
        *a = a.wrapping_add(*b);
        *c = c.wrapping_sub(*g);
        *h ^= *b >> 23;
        *b = b.wrapping_add(*c);
        *d = d.wrapping_sub(*h);
        *a ^= *c << 15;
        *c = c.wrapping_add(*d);
        *e = e.wrapping_sub(*a);
        *b ^= *d >> 14;
        *d = d.wrapping_add(*e);
        *f = f.wrapping_sub(*b);
        *c ^= *e << 20;
        *e = e.wrapping_add(*f);
        *g = g.wrapping_sub(*c);
        *d ^= *f >> 17;
        *f = f.wrapping_add(*g);
        *h = h.wrapping_sub(*d);
        *e ^= *g << 14;
        *g = g.wrapping_add(*h);
    }

    fn randinit(&mut self) {
        let mut a = GOLDEN_RATIO;
        let mut b = GOLDEN_RATIO;
        let mut c = GOLDEN_RATIO;
        let mut d = GOLDEN_RATIO;
        let mut e = GOLDEN_RATIO;
        let mut f = GOLDEN_RATIO;
        let mut g = GOLDEN_RATIO;
        let mut h = GOLDEN_RATIO;

        for _ in 0..4 {
            Self::mix(&mut a, &mut b, &mut c, &mut d, &mut e, &mut f, &mut g, &mut h);
        }

        for i in (0..RAND_SIZ).step_by(8) {
            a = a.wrapping_add(self.randrsl[i]);
            b = b.wrapping_add(self.randrsl[i + 1]);
            c = c.wrapping_add(self.randrsl[i + 2]);
            d = d.wrapping_add(self.randrsl[i + 3]);
            e = e.wrapping_add(self.randrsl[i + 4]);
            f = f.wrapping_add(self.randrsl[i + 5]);
            g = g.wrapping_add(self.randrsl[i + 6]);
            h = h.wrapping_add(self.randrsl[i + 7]);
            Self::mix(&mut a, &mut b, &mut c, &mut d, &mut e, &mut f, &mut g, &mut h);
            self.mm[i] = a;
            self.mm[i + 1] = b;
            self.mm[i + 2] = c;
            self.mm[i + 3] = d;
            self.mm[i + 4] = e;
            self.mm[i + 5] = f;
            self.mm[i + 6] = g;
            self.mm[i + 7] = h;
        }

        for i in (0..RAND_SIZ).step_by(8) {
            a = a.wrapping_add(self.mm[i]);
            b = b.wrapping_add(self.mm[i + 1]);
            c = c.wrapping_add(self.mm[i + 2]);
            d = d.wrapping_add(self.mm[i + 3]);
            e = e.wrapping_add(self.mm[i + 4]);
            f = f.wrapping_add(self.mm[i + 5]);
            g = g.wrapping_add(self.mm[i + 6]);
            h = h.wrapping_add(self.mm[i + 7]);
            Self::mix(&mut a, &mut b, &mut c, &mut d, &mut e, &mut f, &mut g, &mut h);
            self.mm[i] = a;
            self.mm[i + 1] = b;
            self.mm[i + 2] = c;
            self.mm[i + 3] = d;
            self.mm[i + 4] = e;
            self.mm[i + 5] = f;
            self.mm[i + 6] = g;
            self.mm[i + 7] = h;
        }

        self.isaac64();
        self.randcnt = RAND_SIZ;
    }

    fn isaac64(&mut self) {
        let mut a = self.aa;
        self.cc = self.cc.wrapping_add(1);
        let mut b = self.bb.wrapping_add(self.cc);

        let half = RAND_SIZ / 2;
        for m in 0..half {
            let m2 = m + half;
            let shift_a = match m & 3 {
                0 => !(a ^ (a << 21)),
                1 => a ^ (a >> 5),
                2 => a ^ (a << 12),
                _ => a ^ (a >> 33),
            };
            let x = self.mm[m];
            a = shift_a.wrapping_add(self.mm[m2]);
            let y = Self::ind(&self.mm, x).wrapping_add(a).wrapping_add(b);
            self.mm[m] = y;
            b = Self::ind(&self.mm, y >> 8).wrapping_add(x);
            self.randrsl[m] = b;
        }

        for m in half..RAND_SIZ {
            let m2 = m - half;
            let shift_a = match m & 3 {
                0 => !(a ^ (a << 21)),
                1 => a ^ (a >> 5),
                2 => a ^ (a << 12),
                _ => a ^ (a >> 33),
            };
            let x = self.mm[m];
            a = shift_a.wrapping_add(self.mm[m2]);
            let y = Self::ind(&self.mm, x).wrapping_add(a).wrapping_add(b);
            self.mm[m] = y;
            b = Self::ind(&self.mm, y >> 8).wrapping_add(x);
            self.randrsl[m] = b;
        }

        self.bb = b;
        self.aa = a;
    }

    #[inline]
    pub fn next_u64(&mut self) -> u64 {
        if self.randcnt == 0 {
            self.isaac64();
            self.randcnt = RAND_SIZ;
        }
        self.randcnt -= 1;
        self.randrsl[self.randcnt]
    }
}

/// Generates `len` keystream bytes using Big-Endian 64-bit ISAAC-64 outputs.
pub fn generate_keystream(decode_key: u64, len: usize) -> Vec<u8> {
    let mut prng = Isaac64::new(decode_key);
    let mut out = Vec::with_capacity(len);
    while out.len() < len {
        let word = prng.next_u64().to_be_bytes();
        let take = (len - out.len()).min(8);
        out.extend_from_slice(&word[..take]);
    }
    out
}

/// Decrypts WeChat Channels video bytes in-place (only the first 128 KB is XOR-encrypted).
pub fn decrypt_wechat_video_in_place(data: &mut [u8], decode_key: u64) {
    let limit = data.len().min(ENCRYPTED_HEADER_LEN);
    let keystream = generate_keystream(decode_key, limit);
    for (b, k) in data[..limit].iter_mut().zip(keystream.iter()) {
        *b ^= *k;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn xor_roundtrip_restores_original_bytes() {
        let original: Vec<u8> = (0..140_000).map(|i| (i % 251) as u8).collect();
        let mut buf = original.clone();
        let key = 123_456_789_012_345u64;

        // Encrypt
        decrypt_wechat_video_in_place(&mut buf, key);
        assert_ne!(&buf[..32], &original[..32]);
        // Tail beyond 128 KB remains untouched
        assert_eq!(&buf[ENCRYPTED_HEADER_LEN..], &original[ENCRYPTED_HEADER_LEN..]);

        // Decrypt
        decrypt_wechat_video_in_place(&mut buf, key);
        assert_eq!(buf, original);
    }
}
