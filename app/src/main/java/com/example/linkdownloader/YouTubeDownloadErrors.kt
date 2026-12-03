package com.example.linkdownloader

internal fun youtubeFormatSelectors(audioOnly: Boolean, maxHeight: Int): List<String> =
    if (audioOnly) {
        listOf("bestaudio[ext=m4a]/bestaudio", "bestaudio[ext=webm]")
    } else {
        listOf(
            "best[height<=$maxHeight][ext=mp4][acodec!=none]" +
                "/best[height<=$maxHeight][acodec!=none]/best[acodec!=none]/best",
            "best[height<=$maxHeight][ext=webm][acodec!=none]"
        )
    }

internal fun ytDlpFailureMessage(exitCode: Int, errorOutput: String): String =
    errorOutput.takeIf { it.isNotBlank() } ?: "yt-dlp failed with exit code $exitCode"

internal fun http403Message(error: Throwable): String? =
    generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .firstOrNull {
            it.contains("403") || it.contains("Forbidden", ignoreCase = true)
        }
