package com.kasthuri.jarvis.stt.core

import java.io.File

/**
 * The speech models this test build can download. None of them is inside the app: each is
 * fetched from Hugging Face the first time it's wanted, at a fixed revision, and can be deleted.
 */
object ModelCatalog {

    enum class Kind { MOONSHINE, CONFORMER_CTC, VAD, SOUND_PRINTS }

    class Entry(
        val id: String,
        val label: String,
        /** "en" or "te". */
        val language: String,
        val kind: Kind,
        val licence: String,
        /** Base address of the files, ending in "/". */
        val base: String,
        /** Files to fetch, with their approximate size in MB (shown before downloading). */
        val files: List<Pair<String, Int>>,
        val note: String,
        /** SHA-256 of each file by its name, checked after downloading. */
        val sha256: Map<String, String> = emptyMap(),
    ) {
        val sizeMb: Int get() = files.sumOf { it.second }
        fun url(file: String) = base + file
        /** Where [file] is kept on the phone: just its name. */
        fun local(file: String) = file.substringAfterLast('/')
    }

    val ENGLISH_TINY = Entry(
        id = "moonshine-tiny-en",
        label = "Moonshine Tiny (English)",
        language = "en",
        kind = Kind.MOONSHINE,
        licence = "MIT",
        base = "https://huggingface.co/onnx-community/moonshine-tiny-ONNX/resolve/a6da1241cd305dcd64eab1edbd615f2bb9aabb95/",
        files = listOf(
            "onnx/encoder_model_quantized.onnx" to 8,
            "onnx/decoder_model_merged_quantized.onnx" to 20,
            "tokenizer.json" to 4,
        ),
        note = "smallest; in our test on Indian-accented speech it got about half the words wrong",
        sha256 = mapOf(
            "encoder_model_quantized.onnx" to "c6fc4b7bc5af75c0591fd157a1f3829b533d18e9769a888fd95a62e470dd4f4a",
            "decoder_model_merged_quantized.onnx" to "eed87831c3a6103534aae7d47a5d485025c659a1323901513961c39fe8a1a367",
            "tokenizer.json" to "7b913404bdd039af4756783218af4440bc07fb7d6d8258d677e34f95b3ec416f",
        ),
    )

    val ENGLISH_BASE = Entry(
        id = "moonshine-base-en",
        label = "Moonshine Base (English)",
        language = "en",
        kind = Kind.MOONSHINE,
        licence = "MIT",
        base = "https://huggingface.co/onnx-community/moonshine-base-ONNX/resolve/02858c8ea265e086aeb6d20413c223dfd9206bec/",
        files = listOf(
            "onnx/encoder_model_quantized.onnx" to 21,
            "onnx/decoder_model_merged_quantized.onnx" to 43,
            "tokenizer.json" to 4,
        ),
        note = "recommended: in our test on Indian-accented speech it made a fifth fewer mistakes than Tiny",
        sha256 = mapOf(
            "encoder_model_quantized.onnx" to "1dd9ab0a7f987113d30affcba5a068d11c8f90fa0223caa3e491ade431ad9751",
            "decoder_model_merged_quantized.onnx" to "cc9f3cd6698a369c6008b41aa60aa3fb3322e7f03c9bdf19d8e6b7200afca4f3",
            "tokenizer.json" to "7b913404bdd039af4756783218af4440bc07fb7d6d8258d677e34f95b3ec416f",
        ),
    )

    val TELUGU = Entry(
        id = "indicconformer-te",
        label = "IndicConformer (Telugu)",
        language = "te",
        kind = Kind.CONFORMER_CTC,
        licence = "MIT (AI4Bharat model), Apache 2.0 (this compressed pack)",
        base = "https://huggingface.co/nmukthap/vertexvoice-indic/resolve/10c4d4be11a187fc515840f290b6a11d9d66412f/te/",
        files = listOf(
            "model.int8.opt.onnx" to 1,
            "model.int8.opt.onnx.data" to 136,
            "vocab.txt" to 0,
            "mel_filters.json" to 0,
            "hanning_window.json" to 0,
        ),
        note = "AI4Bharat's Telugu model, trained on Indian speech; writes English words in Telugu letters",
        sha256 = mapOf(
            "model.int8.opt.onnx" to "9c36b34adcf4c90112972f82ade18879f8f9875dd6a750a70ab189ea1d6f2c7a",
            "model.int8.opt.onnx.data" to "3302642a480f7e4ec9e674c621a2aa7dc444ea31f29a8e06ab0f82ac0bb11c99",
            "vocab.txt" to "dc0b7bbb9eca8d3c8aebf1eb86e3144c90d692b4008cf5a32d46437b942b23ac",
            "mel_filters.json" to "a48de194763e82cd45915888d9b56c2f6f9f9fc219a7983847c00a21440e0c93",
            "hanning_window.json" to "1feb80a8f0196c78af4513f5fe7ca7bf9b0a9764e53d078c6a7af960d8efda5b",
        ),
    )

    /** The voice detector that finds where sentences start and end; downloaded with any model. */
    val VAD = Entry(
        id = "silero-vad",
        label = "Silero VAD (voice detector)",
        language = "",
        kind = Kind.VAD,
        licence = "MIT",
        base = "https://raw.githubusercontent.com/snakers4/silero-vad/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4/src/silero_vad/data/",
        files = listOf("silero_vad.onnx" to 2),
        note = "finds where you start and stop talking",
        sha256 = mapOf("silero_vad.onnx" to "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
    )

    /** Turns sound into numbers that can be compared, for hearing the agent's name. Downloaded when that is turned on. */
    val SOUND_PRINTS = Entry(
        id = "sound-prints",
        label = "Speech embedding (hears the name)",
        language = "",
        kind = Kind.SOUND_PRINTS,
        licence = "Apache 2.0",
        base = "https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/",
        files = listOf("melspectrogram.onnx" to 1, "embedding_model.onnx" to 1),
        note = "compares what it hears with the name you taught it",
        sha256 = mapOf(
            "melspectrogram.onnx" to "ba2b0e0f8b7b875369a2c89cb13360ff53bac436f2895cced9f479fa65eb176f",
            "embedding_model.onnx" to "70d164290c1d095d1d4ee149bc5e00543250a7316b59f31d056cff7bd3075c1f",
        ),
    )

    val english = listOf(ENGLISH_BASE, ENGLISH_TINY)
    /** The speech models the user picks from. */
    val all = english + TELUGU

    fun byId(id: String): Entry? = all.firstOrNull { it.id == id }

    /** Opens the model in [dir], which holds the entry's files. */
    fun open(entry: Entry, dir: File, threads: Int): Recognizer = when (entry.kind) {
        Kind.VAD, Kind.SOUND_PRINTS -> error("${entry.label} isn't a speech model")
        Kind.CONFORMER_CTC -> ConformerCtc(dir, threads)
        Kind.MOONSHINE -> {
            val names = entry.files.map { it.first.substringAfterLast('/') }
            Moonshine(
                encoder = File(dir, names.first { it.startsWith("encoder") }),
                decoder = File(dir, names.first { it.startsWith("decoder") && !it.contains("with_past") }),
                decoderWithPast = names.firstOrNull { it.contains("with_past") }?.let { File(dir, it) },
                tokenizer = File(dir, "tokenizer.json"),
                threads = threads,
            )
        }
    }
}
