package com.catcam.shared

internal fun runtimeDetails(
    packageName: String, model: String, release: String, api: Int, abis: List<String>
) = linkedMapOf(
    "Package" to packageName,
    "Model" to model.ifBlank { "Unknown" },
    "Android" to "$release (API $api)",
    "Supported ABIs" to abis.filter { it.isNotBlank() }.joinToString().ifEmpty { "Unknown" }
)
