package com.companion.cc.data.remote.model

import com.google.gson.annotations.SerializedName

/** Missing or incomplete entries are not proof that the service has a usable model. */
data class ModelsResponse(@SerializedName("data") val data: List<ModelInfo?>?)

data class ModelInfo(@SerializedName("id") val id: String?)
