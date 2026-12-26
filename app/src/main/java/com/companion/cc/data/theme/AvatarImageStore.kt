package com.companion.cc.data.theme

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Picker grants and camera cache files are temporary. Keep only a small, metadata-free copy. */
internal object AvatarImageStore {
    private fun directory(context: Context) = File(context.noBackupFilesDir, "profile-avatars")

    suspend fun stage(context: Context, source: Uri): Uri {
        require(source.scheme == ContentResolver.SCHEME_CONTENT) { "请选择本机图片" }
        val request = ImageRequest.Builder(context)
            .data(source)
            .size(512)
            .scale(Scale.FIT)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .networkCachePolicy(CachePolicy.DISABLED)
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult
        val bitmap = (result?.drawable as? BitmapDrawable)?.bitmap
            ?: throw IOException("Cannot decode avatar")
        return saveBitmap(context, bitmap)
    }

    internal suspend fun saveBitmap(context: Context, bitmap: Bitmap): Uri {
        var pending: File? = null
        try {
            val uri = withContext(Dispatchers.IO) {
                val root = directory(context)
                if (!root.isDirectory && !root.mkdirs()) throw IOException("Cannot create avatar directory")
                val transparent = bitmap.hasAlpha()
                val file = File.createTempFile("avatar-", if (transparent) ".png" else ".jpg", root)
                pending = file
                file.outputStream().use { output ->
                    val format = if (transparent) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    if (!bitmap.compress(format, 92, output)) throw IOException("Cannot encode avatar")
                }
                Uri.parse(file.toURI().toASCIIString())
            }
            pending = null
            return uri
        } finally {
            pending?.let { file -> withContext(NonCancellable + Dispatchers.IO) { file.delete() } }
        }
    }

    /** Never delete a legacy picker URI, a user-supplied file, or a different feature's data. */
    suspend fun discard(context: Context, reference: String?) {
        if (reference == null || !reference.startsWith("file:")) return
        withContext(NonCancellable + Dispatchers.IO) {
            val path = Uri.parse(reference).path ?: return@withContext
            val file = File(path)
            if (file.parentFile == directory(context).absoluteFile && file.name.startsWith("avatar-") && file.isFile) file.delete()
        }
    }
}
