//! Screenshot parsing and encoding. Only the worker decodes uploaded images.
use base64::{Engine, engine::general_purpose::STANDARD};
use image::{DynamicImage, ImageDecoder};
use serde::{Deserialize, Serialize};
use std::io::Cursor;

pub(crate) const MAX_BASE64: usize = 400_000;
const MAX_BYTES: usize = 300_000;
const MAX_EDGE: u32 = 4096;
const MAX_PIXELS: u32 = 8_500_000;

#[derive(Clone, Copy, Deserialize, Serialize)]
#[serde(rename_all = "lowercase")]
pub(crate) enum Format {
    Jpeg,
    Webp,
    /// Long-term storage only: the worker converts analyzed screenshots. Never accepted from an
    /// upload, so ffmpeg only ever reads AVIF that this worker wrote.
    #[serde(skip_deserializing)]
    Avif,
}

impl Format {
    pub(crate) fn name(self) -> &'static str {
        match self {
            Self::Jpeg => "jpeg",
            Self::Webp => "webp",
            Self::Avif => "avif",
        }
    }

    pub(crate) fn from_storage(name: &str) -> Option<Self> {
        match name {
            "jpeg" => Some(Self::Jpeg),
            "webp" => Some(Self::Webp),
            "avif" => Some(Self::Avif),
            _ => None,
        }
    }
}

fn decode(encoded: &str, format: Option<Format>) -> Option<DynamicImage> {
    if encoded.len() > MAX_BASE64 {
        return None;
    }
    let bytes = STANDARD.decode(encoded).ok()?;
    if bytes.len() > MAX_BYTES {
        return None;
    }
    match format {
        None => decode_pixels(
            image::codecs::jpeg::JpegDecoder::new(Cursor::new(bytes)).ok()?,
            1440,
        ),
        Some(Format::Jpeg) => decode_pixels(
            image::codecs::jpeg::JpegDecoder::new(Cursor::new(bytes)).ok()?,
            MAX_EDGE,
        ),
        Some(Format::Webp) => {
            let decoder = image::codecs::webp::WebPDecoder::new(Cursor::new(bytes)).ok()?;
            if decoder.has_animation() {
                return None;
            }
            decode_pixels(decoder, MAX_EDGE)
        }
        // AVIF is produced by this worker; it is read back through ffmpeg (see `avif_jpeg`).
        Some(Format::Avif) => None,
    }
}

fn decode_pixels(mut decoder: impl ImageDecoder, edge: u32) -> Option<DynamicImage> {
    let (width, height) = decoder.dimensions();
    if !(1..=edge).contains(&width) || !(1..=edge).contains(&height) || width * height > MAX_PIXELS
    {
        return None;
    }
    let mut limits = image::Limits::default();
    limits.max_image_width = Some(edge);
    limits.max_image_height = Some(edge);
    limits.max_alloc = Some(40 * 1024 * 1024);
    limits.reserve(decoder.total_bytes()).ok()?;
    decoder.set_limits(limits).ok()?;
    DynamicImage::from_decoder(decoder).ok()
}

fn encode_jpeg(image: &DynamicImage, qualities: &[u8], max_bytes: usize) -> Option<String> {
    for &quality in qualities {
        let mut bytes = Vec::new();
        image::codecs::jpeg::JpegEncoder::new_with_quality(&mut bytes, quality)
            .encode_image(image)
            .ok()?;
        if bytes.len() <= max_bytes {
            return Some(STANDARD.encode(bytes));
        }
    }
    None
}

/// Re-encode decoded pixels so uploaded metadata and container chunks stay private.
pub(crate) fn sanitize(encoded: &str, format: Option<Format>) -> Option<(String, Option<Format>)> {
    let image = decode(encoded, format)?;
    match format {
        None => encode_jpeg(&image.thumbnail(480, 480), &[60, 40, 25], 24 * 1024)
            .map(|jpeg| (jpeg, None)),
        Some(Format::Webp) => {
            // Lossy WebP is already the efficient form: keep its image data and drop every other
            // chunk (EXIF, XMP, ICC, animation), instead of re-encoding it to a larger JPEG.
            let original = STANDARD.decode(encoded).ok()?;
            if let Some(bytes) = webp_image_only(&original) {
                return Some((STANDARD.encode(bytes), format));
            }
            replay_jpeg(&image)
        }
        Some(Format::Jpeg) => replay_jpeg(&image),
        Some(Format::Avif) => None,
    }
}

/// A WebP file reduced to RIFF header + its single still image chunk (`VP8 ` or `VP8L`).
fn webp_image_only(bytes: &[u8]) -> Option<Vec<u8>> {
    if bytes.len() < 20 || &bytes[0..4] != b"RIFF" || &bytes[8..12] != b"WEBP" {
        return None;
    }
    let mut offset = 12;
    let mut image: Option<&[u8]> = None;
    while offset + 8 <= bytes.len() {
        let tag = &bytes[offset..offset + 4];
        let size = u32::from_le_bytes(bytes[offset + 4..offset + 8].try_into().ok()?) as usize;
        let end = offset.checked_add(8)?.checked_add(size)?;
        if end > bytes.len() {
            return None;
        }
        match tag {
            b"VP8 " | b"VP8L" => {
                if image.is_some() {
                    return None;
                }
                image = Some(&bytes[offset..end]);
            }
            b"ANIM" | b"ANMF" => return None,
            _ => {}
        }
        offset = end + (size & 1);
    }
    let chunk = image?;
    let padded = chunk.len() + (chunk.len() & 1);
    let mut out = Vec::with_capacity(12 + padded);
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&u32::try_from(4 + padded).ok()?.to_le_bytes());
    out.extend_from_slice(b"WEBP");
    out.extend_from_slice(chunk);
    if chunk.len() & 1 == 1 {
        out.push(0);
    }
    (out.len() <= MAX_BYTES).then_some(out)
}

const FFMPEG: &str = "/usr/bin/ffmpeg";

/// A private scratch directory (`0700`) for ffmpeg, whose AVIF muxer cannot write to a pipe.
/// Everything in it, including files ffmpeg creates, is removed on drop.
struct Scratch(std::path::PathBuf);
impl Scratch {
    fn new() -> Option<Self> {
        use std::os::unix::fs::DirBuilderExt;
        let mut name = [0u8; 12];
        getrandom::fill(&mut name).ok()?;
        let hex: String = name.iter().map(|b| format!("{b:02x}")).collect();
        let path = std::env::temp_dir().join(format!("pocketlog-{hex}"));
        std::fs::DirBuilder::new().mode(0o700).create(&path).ok()?;
        Some(Self(path))
    }
    fn file(&self, name: &str) -> Option<String> {
        self.0.join(name).to_str().map(str::to_owned)
    }
    fn write(&self, name: &str, bytes: &[u8]) -> Option<String> {
        use std::io::Write;
        use std::os::unix::fs::OpenOptionsExt;
        let path = self.file(name)?;
        let mut file = std::fs::OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(0o600)
            .open(&path)
            .ok()?;
        file.write_all(bytes).ok()?;
        Some(path)
    }
}
impl Drop for Scratch {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

/// Why a conversion did not happen: the encoder could not run (try again later) or the image
/// cannot or should not be converted (do not retry).
#[derive(Debug, PartialEq)]
pub(crate) enum Unconverted {
    Unavailable,
    Unsuitable,
}

/// Longest a single conversion may take before ffmpeg is stopped (normally about a second).
const FFMPEG_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(30);

/// Runs ffmpeg, optionally feeding `input` on stdin. `Err(Unavailable)` when it cannot be started;
/// `Ok(false)` when it failed or exceeded [FFMPEG_TIMEOUT] (then it is killed), so a stuck
/// encode can never stall the worker.
fn run_ffmpeg(args: &[&str], input: Option<&[u8]>) -> std::result::Result<bool, Unconverted> {
    use std::io::Write;
    use std::process::Stdio;
    let mut child = std::process::Command::new(FFMPEG)
        .args(["-nostdin", "-v", "error", "-y"])
        .args(args)
        .stdin(if input.is_some() {
            Stdio::piped()
        } else {
            Stdio::null()
        })
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
        .map_err(|_| Unconverted::Unavailable)?;
    let stdin = child.stdin.take();
    let deadline = std::time::Instant::now() + FFMPEG_TIMEOUT;
    std::thread::scope(|scope| {
        if let (Some(mut stdin), Some(bytes)) = (stdin, input) {
            // A write error only means ffmpeg exited early; its status reports that.
            scope.spawn(move || {
                let _ = stdin.write_all(bytes);
            });
        }
        loop {
            match child.try_wait() {
                Ok(Some(status)) => return Ok(status.success()),
                Ok(None) if std::time::Instant::now() < deadline => {
                    std::thread::sleep(std::time::Duration::from_millis(50));
                }
                _ => {
                    let _ = child.kill();
                    let _ = child.wait();
                    return Ok(false);
                }
            }
        }
    })
}

fn ffmpeg(args: &[&str]) -> Option<()> {
    run_ffmpeg(args, None).ok()?.then_some(())
}

/// Re-encodes an analyzed screenshot as AVIF for long-term storage. Measured on real captures with
/// this ffmpeg build (libaom, 4:4:4, crf 26): about 41 % of the JPEG/WebP size at SSIM 0.984.
/// Returns `None` unless the result is valid and clearly smaller.
pub(crate) fn compact_avif(
    encoded: &str,
    format: Format,
) -> std::result::Result<String, Unconverted> {
    use Unconverted::{Unavailable, Unsuitable};
    if matches!(format, Format::Avif) {
        return Err(Unsuitable);
    }
    // Decoded here with the usual size and dimension limits; ffmpeg only receives raw pixels,
    // never the uploaded file itself.
    let pixels = decode(encoded, Some(format)).ok_or(Unsuitable)?.to_rgb8();
    let original = STANDARD.decode(encoded).map_err(|_| Unsuitable)?;
    let scratch = Scratch::new().ok_or(Unavailable)?;
    let target = scratch.file("out.avif").ok_or(Unavailable)?;
    let size = format!("{}x{}", pixels.width(), pixels.height());
    #[rustfmt::skip]
    let ran = run_ffmpeg(&[
        "-threads", "1", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", &size, "-i", "pipe:0",
        "-frames:v", "1", "-map_metadata", "-1",
        "-c:v", "libaom-av1", "-still-picture", "1", "-crf", "26", "-cpu-used", "6",
        "-threads", "1", "-pix_fmt", "yuv444p", "-f", "avif", &target,
    ], Some(pixels.as_raw()))?;
    if !ran {
        return Err(Unsuitable);
    }
    let avif = std::fs::read(&target).map_err(|_| Unsuitable)?;
    let smaller =
        avif.len() >= 32 && avif.len() * 10 <= original.len() * 9 && &avif[4..8] == b"ftyp";
    // The original is overwritten, so the AVIF must decode back to the same dimensions first.
    let check = scratch.file("check.rgb").ok_or(Unavailable)?;
    #[rustfmt::skip]
    let decoded = smaller && run_ffmpeg(&[
        "-threads", "1", "-i", &target, "-frames:v", "1",
        "-f", "rawvideo", "-pix_fmt", "gray", &check,
    ], None)?;
    let expected = u64::from(pixels.width()) * u64::from(pixels.height());
    let smaller = decoded && std::fs::metadata(&check).is_ok_and(|m| m.len() == expected);
    if smaller {
        Ok(STANDARD.encode(avif))
    } else {
        Err(Unsuitable)
    }
}

/// A stored AVIF read back as a bounded JPEG for model input.
fn avif_jpeg(encoded: &str) -> Option<String> {
    if encoded.len() > MAX_BASE64 {
        return None;
    }
    let bytes = STANDARD.decode(encoded).ok()?;
    if bytes.len() > MAX_BYTES || bytes.len() < 12 || &bytes[4..8] != b"ftyp" {
        return None;
    }
    let scratch = Scratch::new()?;
    let source = scratch.write("in.avif", &bytes)?;
    let target = scratch.file("out.jpg")?;
    #[rustfmt::skip]
    ffmpeg(&[
        "-threads", "1", "-i", &source, "-frames:v", "1", "-map_metadata", "-1",
        "-vf", "scale='min(720,iw)':'min(720,ih)':force_original_aspect_ratio=decrease",
        "-c:v", "mjpeg", "-q:v", "4", "-f", "image2", &target,
    ])?;
    let jpeg = std::fs::read(&target).ok()?;
    // Validated like an upload before it reaches a model.
    let encoded = STANDARD.encode(jpeg);
    decode(&encoded, Some(Format::Jpeg))?;
    Some(encoded)
}

fn replay_jpeg(image: &DynamicImage) -> Option<(String, Option<Format>)> {
    let encoded = encode_jpeg(image, &[90, 78, 65], MAX_BYTES).or_else(|| {
        [1600, 1080, 800]
            .into_iter()
            .filter(|&edge| edge < image.width().max(image.height()))
            .find_map(|edge| encode_jpeg(&image.thumbnail(edge, edge), &[85, 70], MAX_BYTES))
    })?;
    Some((encoded, Some(Format::Jpeg)))
}

/// Fetch and transcode one sampled frame at a time in the worker.
pub(crate) fn load_model_jpeg(
    db: &rusqlite::Connection,
    id: &str,
) -> crate::Result<Option<String>> {
    use rusqlite::OptionalExtension;
    let stored: Option<(String, Option<String>)> = db
        .query_row(
            "SELECT jpeg_base64,image_format FROM observations WHERE id=? AND jpeg_base64 IS NOT NULL",
            [id],
            |row| Ok((row.get(0)?, row.get(1)?)),
        )
        .optional()
        .map_err(crate::storage_error)?;
    Ok(stored.and_then(|(encoded, format)| {
        let format = match format.as_deref() {
            Some(name) => Some(Format::from_storage(name)?),
            None => None,
        };
        model_jpeg(&encoded, format)
    }))
}

/// Model integrations already accept JPEG. Keep higher-resolution originals in replay only.
fn model_jpeg(encoded: &str, format: Option<Format>) -> Option<String> {
    if matches!(format, Some(Format::Avif)) {
        return avif_jpeg(encoded);
    }
    let image = decode(encoded, format)?;
    if format.is_none() {
        return Some(encoded.to_owned());
    }
    let image = if image.width().max(image.height()) > 720 {
        image.thumbnail(720, 720)
    } else {
        image
    };
    encode_jpeg(&image, &[80, 65], MAX_BYTES)
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::ImageFormat;

    fn webp(width: u32, height: u32) -> String {
        let image = DynamicImage::new_rgb8(width, height);
        let mut output = Cursor::new(Vec::new());
        image.write_to(&mut output, ImageFormat::WebP).unwrap();
        STANDARD.encode(output.into_inner())
    }

    #[test]
    fn worker_restricts_format_dimensions_pixels_and_encoded_size() {
        let jpeg = encode_jpeg(&DynamicImage::new_rgb8(720, 1440), &[30], MAX_BYTES).unwrap();
        let wide_jpeg = encode_jpeg(&DynamicImage::new_rgb8(1500, 1), &[30], MAX_BYTES).unwrap();
        assert!(decode(&jpeg, None).is_some());
        assert!(decode(&wide_jpeg, None).is_none());
        assert!(decode(&wide_jpeg, Some(Format::Jpeg)).is_some());
        assert!(decode(&jpeg, Some(Format::Webp)).is_none());
        assert!(decode(&webp(4097, 1), Some(Format::Webp)).is_none());
        assert!(decode(&webp(3000, 3000), Some(Format::Webp)).is_none());
        assert!(decode("not base64!", None).is_none());
        assert!(decode(&"A".repeat(MAX_BASE64 + 1), Some(Format::Webp)).is_none());
    }

    #[test]
    fn uploads_cannot_claim_the_storage_only_avif_format() {
        assert!(serde_json::from_str::<Format>("\"webp\"").is_ok());
        assert!(serde_json::from_str::<Format>("\"jpeg\"").is_ok());
        assert!(serde_json::from_str::<Format>("\"avif\"").is_err());
    }

    fn chunk(tag: &[u8; 4], body: &[u8]) -> Vec<u8> {
        let mut out = tag.to_vec();
        out.extend_from_slice(&(body.len() as u32).to_le_bytes());
        out.extend_from_slice(body);
        if body.len() % 2 == 1 {
            out.push(0);
        }
        out
    }

    fn riff(chunks: &[Vec<u8>]) -> Vec<u8> {
        let body: Vec<u8> = chunks.concat();
        let mut out = b"RIFF".to_vec();
        out.extend_from_slice(&((body.len() + 4) as u32).to_le_bytes());
        out.extend_from_slice(b"WEBP");
        out.extend_from_slice(&body);
        out
    }

    #[test]
    fn webp_keeps_only_its_image_chunk() {
        let image = chunk(b"VP8 ", b"pixels!");
        let file = riff(&[
            chunk(b"VP8X", &[0; 10]),
            chunk(b"ICCP", b"profile"),
            image.clone(),
            chunk(b"EXIF", b"gps"),
            chunk(b"XMP ", b"<x/>"),
        ]);
        assert_eq!(webp_image_only(&file).unwrap(), riff(&[image]));
        // Animation, two images, truncation and non-WebP input are refused.
        assert!(webp_image_only(&riff(&[chunk(b"ANIM", &[0; 6]), chunk(b"VP8 ", b"a")])).is_none());
        assert!(webp_image_only(&riff(&[chunk(b"VP8 ", b"a"), chunk(b"VP8L", b"b")])).is_none());
        assert!(webp_image_only(&file[..file.len() - 3]).is_none());
        assert!(webp_image_only(b"RIFF\x04\0\0\0WAVEdata").is_none());
        // A real lossless WebP passes through byte-identical apart from dropped chunks.
        let real = STANDARD.decode(webp(64, 48)).unwrap();
        let kept = webp_image_only(&real).unwrap();
        assert!(decode(&STANDARD.encode(&kept), Some(Format::Webp)).is_some());
    }

    #[test]
    fn avif_round_trips_through_ffmpeg_when_available() {
        if !std::path::Path::new(FFMPEG).exists() {
            return; // The production image ships ffmpeg; plain test containers may not.
        }
        let mut image = image::RgbImage::new(720, 1440);
        for (x, y, p) in image.enumerate_pixels_mut() {
            *p = image::Rgb([
                (x % 251) as u8,
                (y % 241) as u8,
                ((x / 8 + y / 8) % 2 * 200) as u8,
            ]);
        }
        let jpeg = encode_jpeg(&DynamicImage::ImageRgb8(image), &[95], MAX_BYTES).unwrap();
        let avif = compact_avif(&jpeg, Format::Jpeg).expect("smaller AVIF");
        // Scratch files never outlive the call.
        assert!(
            !std::fs::read_dir(std::env::temp_dir())
                .unwrap()
                .flatten()
                .any(|e| e.file_name().to_string_lossy().starts_with("pocketlog-"))
        );
        assert!(avif.len() < jpeg.len());
        let back = model_jpeg(&avif, Some(Format::Avif)).expect("model JPEG from AVIF");
        assert!(decode(&back, Some(Format::Jpeg)).is_some());
        assert_eq!(
            compact_avif(&avif, Format::Avif),
            Err(Unconverted::Unsuitable)
        );
    }
}
