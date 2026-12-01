package au.datacube.app.models

/**
 * Downloads are enabled only for explicitly reviewed artifacts with immutable source
 * revisions and publisher-supplied SHA-256 hashes. Do not accept an arbitrary URL
 * or a hash fetched from the same untrusted redirect as the model bytes.
 */
data class VerifiedModelArtifact(
    val modelId: String,
    val fileName: String,
    val url: String,
    val sha256: String,
    val maximumBytes: Long,
    val displaySize: String,
    val license: String,
    val directDownload: Boolean = true
) {
    init {
        require(modelId.matches(Regex("[a-z0-9][a-z0-9._-]{1,80}")))
        require(fileName.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{1,119}")))
        require(sha256.matches(Regex("[a-f0-9]{64}")))
        require(maximumBytes in 1L..(8L * 1024 * 1024 * 1024))
        require(url.startsWith("https://huggingface.co/"))
        require(!url.contains("..") && !url.contains('?') && !url.contains('#'))
    }
}

object VerifiedModelDownloads {
    /**
     * Public Apache 2.0 LiteRT-LM model. Revision, filename and SHA-256 were
     * checked against the Hugging Face upstream file page on 2026-11-23.
     * This establishes byte integrity, NOT Android runtime compatibility.
     */
    private val qwen3Small = VerifiedModelArtifact(
        modelId = "qwen3-0.6b-litert",
        fileName = "Qwen3-0.6B.litertlm",
        url = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/e6687177e00897731e7716267eebd4eba0dde7c2/Qwen3-0.6B.litertlm",
        sha256 = "c5f39b4191926786c3e6668b62af4d6eb15248dfc7a5348252a9b406f33f2108",
        maximumBytes = 800L * 1024 * 1024,
        displaySize = "About 614 MB",
        license = "Apache-2.0"
    )

    /** Publisher's merged PR #1 pins the 373,719,040-byte Apache-2.0 file.
     * Experimental: runtime compatibility is not yet verified on AU Android. */
    private val smolLm2 = VerifiedModelArtifact(
        modelId = "smollm2-360m",
        fileName = "SmolLM2_360M_instruct.litertlm",
        url = "https://huggingface.co/litert-community/SmolLM2-360M-Instruct/resolve/507c99cfe6541ba2bcd84818786f7b025935e5e1/SmolLM2_360M_instruct.litertlm",
        sha256 = "8e2834da211b439751af968ed650febdde5a8cb8d88bc6c1a3059f049caa5c2e",
        maximumBytes = 400_000_000L,
        displaySize = "374 MB",
        license = "Apache-2.0"
    )

    /** Publisher metadata refreshes explicitly targeting LiteRT-LM >= 0.18.
     * Keep optional until AU physical-device tests pass. */
    private val qwen25Medium = VerifiedModelArtifact(
        modelId = "qwen2.5-1.5b",
        fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        url = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/5e6e7a58d03777898b31330a15d2e0a5a9107de3/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        sha256 = "c4a9b7289365ab80fe599b844b77ad253eb3c53fb0e5d963d699146a6f01255e",
        maximumBytes = 1_650_000_000L,
        displaySize = "1.60 GB",
        license = "Apache-2.0"
    )
    // INT4 is substantially smaller than the 2.06 GB alternative.
    private val qwen3Medium = VerifiedModelArtifact(
        modelId = "qwen3-1.7b",
        fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        url = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/87603f0ff3fe74b9b77ed0477edb773b4b596f32/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        sha256 = "2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8",
        maximumBytes = 1_025_000_000L,
        displaySize = "977 MB",
        license = "Apache-2.0"
    )

    // Official source is gated. Independent registries corroborate the expected
    // upstream revision and digest; no mirror or anonymous download is enabled.
    private val gemma3Small = VerifiedModelArtifact(
        modelId = "gemma3-1b",
        fileName = "Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm",
        url = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/d448835d84411a08f577e25f3afebe528402d73b/Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm",
        sha256 = "1325ae366d31950f137c9c357b9fa89448b176d76998180c08ceaca78bba98be",
        maximumBytes = 650_000_000L,
        displaySize = "584 MB",
        license = "Gemma Terms of Use",
        directDownload = false
    )

    /** Official Qwen2 (not Qwen2.5) public INT8 export, independently selectable.
     * Runtime and memory behavior require physical-device testing. */
    private val qwen2Small = VerifiedModelArtifact(
        modelId = "qwen2-0.5b-litert",
        fileName = "Qwen2_0.5B_Instruct.litertlm",
        url = "https://huggingface.co/litert-community/Qwen2-0.5B-Instruct/resolve/0e209e163e1bc302c19d0fb67101e6ca2cdd1fcb/Qwen2_0.5B_Instruct.litertlm",
        sha256 = "0f01cc004b8eb62b92ba6be85ed05a248ba0d2f78af94c4949b313eccfb4c157",
        maximumBytes = 700_000_000L,
        displaySize = "647 MB",
        license = "Apache-2.0"
    )

    fun isExperimental(modelId: String): Boolean =
        modelId in setOf(smolLm2.modelId, qwen25Medium.modelId, qwen3Medium.modelId, gemma3Small.modelId, qwen2Small.modelId)

    /**
     * Public Apache-2.0 EmbeddingGemma 2 text model, official LiteRT community export.
     * Pinned upstream commit and SHA-256 from Hugging Face LFS pointer (2026-11-23).
     */
    private val embeddingGemma2 = VerifiedModelArtifact(
        modelId = "embeddinggemma-2-270m",
        fileName = "embeddinggemma-2-text-270m.litertlm",
        url = "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/9be6e8b90982095dc05c2bd162e4b954ee4dbac7/embeddinggemma-2-text-270m.litertlm",
        sha256 = "2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb",
        maximumBytes = 220L * 1024 * 1024,
        displaySize = "About 165 MB",
        license = "Apache-2.0"
    )

    /**
     * Official LiteRT Community CPU-compatible Gemma 4 exports.
     * SHA-256 values are taken from the pinned Hugging Face Xet pointer pages.
     * Files are Apache-2.0 and ungated; real device RAM/performance varies.
     */
    private val gemma4E2B = VerifiedModelArtifact(
        modelId = "gemma-4-e2b",
        fileName = "gemma-4-E2B-it.litertlm",
        url = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/95d108359598714b42933b5efff29987823e688b/gemma-4-E2B-it.litertlm",
        sha256 = "ab7838cdfc8f77e54d8ca45eadceb20452d9f01e4bfade03e5dce27911b27e42",
        maximumBytes = 3_000_000_000L,
        displaySize = "2.58 GB",
        license = "Apache-2.0"
    )

    private val gemma4E4B = VerifiedModelArtifact(
        modelId = "gemma-4-e4b",
        fileName = "gemma-4-E4B-it.litertlm",
        url = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/28299f30ee4d43294517a4ac93abd6163412f07f/gemma-4-E4B-it.litertlm",
        sha256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0",
        maximumBytes = 4_000_000_000L,
        displaySize = "3.66 GB",
        license = "Apache-2.0"
    )

    /** CPU portable Kokoro 82M MediaPipe Text-to-Speech bundle, Apache-2.0.
     * Pinned Hugging Face revision and upstream SHA-256 (2026-11-23).
     */
    private val kokoroCpu = VerifiedModelArtifact(
        modelId = "kokoro-82m-cpu",
        fileName = "kokoro_int8_fp16.litertlm",
        url = "https://huggingface.co/litert-community/Kokoro-82M/resolve/81e43a025bccabcbbd487f08bc3ebd65b5fc7295/kokoro_int8_fp16.litertlm",
        sha256 = "e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1",
        maximumBytes = 360_000_000L,
        displaySize = "295 MB",
        license = "Apache-2.0"
    )

    /** Older EmbeddingGemma v1 remains publisher/import only. */

    fun find(modelId: String): VerifiedModelArtifact? =
        when (modelId) {
            qwen3Small.modelId -> qwen3Small
            qwen2Small.modelId -> qwen2Small
            smolLm2.modelId -> smolLm2
            qwen25Medium.modelId -> qwen25Medium
            qwen3Medium.modelId -> qwen3Medium
            gemma3Small.modelId -> gemma3Small
            embeddingGemma2.modelId -> embeddingGemma2
            gemma4E2B.modelId -> gemma4E2B
            gemma4E4B.modelId -> gemma4E4B
            kokoroCpu.modelId -> kokoroCpu
            else -> null
        }
}
