package com.companion.cc.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.cc.data.theme.AvatarImageStore
import com.companion.cc.ui.chat.LocalPortraitPicker
import com.companion.cc.ui.components.Avatar
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.theme.tactileClickable
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * 头像设置对话框
 * 支持选择图片、拍照或清除头像
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AvatarSettingsDialog(
    currentAvatarUrl: String?,
    title: String,
    onDismiss: () -> Unit,
    onAvatarSelected: (Uri?) -> Unit,
    onClearAvatar: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current

    var error by rememberSaveable { mutableStateOf<String?>(null) }
    fun launchPicker(action: () -> Unit) {
        error = null
        try {
            action()
        } catch (_: ActivityNotFoundException) {
            error = "找不到可用的相册或相机应用"
        } catch (_: SecurityException) {
            error = "没有访问权限，请检查系统设置"
        }
    }

    var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
    val busy = pending != null
    val imagePickerLauncher = rememberLauncherForActivityResult(LocalPortraitPicker) { pending = it }
    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) pending = photoUri else {
            photoUri?.let { context.contentResolver.delete(it, null, null) }
            photoUri = null
        }
    }
    pending?.let { source ->
        LaunchedEffect(source) {
            val saved = try {
                AvatarImageStore.stage(context, source)
            } catch (_: IOException) {
                error = "无法读取或保存头像，请检查图片和本机可用空间"
                null
            } catch (_: SecurityException) {
                error = "没有读取权限，请重新选择图片"
                null
            } catch (_: IllegalArgumentException) {
                error = "请选择可读取的本机图片"
                null
            }
            if (source == photoUri) {
                withContext(NonCancellable + Dispatchers.IO) { context.contentResolver.delete(source, null, null) }
                photoUri = null
            }
            pending = null
            if (saved != null) onAvatarSelected(saved)
        }
    }

    fun launchCamera() {
        val file = java.io.File(context.cacheDir, "avatar_${System.currentTimeMillis()}.jpg")
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        photoUri = uri
        launchPicker { takePictureLauncher.launch(uri) }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCamera() else error = "需要相机权限才能拍照，也可以从相册选择"
    }

    fun startCamera() {
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            launchCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    V9PMDialogSurface(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                V9PMIconButton(Icons.Default.Close, "关闭", onDismiss, enabled = !busy, size = 48.dp, iconSize = 18.dp)
            }

            Avatar(
                avatarUrl = currentAvatarUrl,
                emoji = null,
                size = 120.dp,
                backgroundColor = MaterialTheme.colorScheme.primaryContainer
            )

            if (busy) Text("正在保存头像…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            error?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
            V9PMActionButton(
                label = "相册",
                icon = Icons.Default.Photo,
                enabled = !busy,
                onClick = { launchPicker { imagePickerLauncher.launch(arrayOf("image/*")) } }
            )
            V9PMActionButton(
                label = "拍照",
                icon = Icons.Default.CameraAlt,
                onClick = ::startCamera,
                enabled = !busy && context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
            )

            if (currentAvatarUrl != null) {
                V9PMActionButton(
                    label = "清除头像",
                    enabled = !busy,
                    onClick = {
                        onClearAvatar()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    destructive = true,
                    height = 44.dp
                )
            }

            V9PMActionButton(label = "取消", onClick = onDismiss, enabled = !busy, modifier = Modifier.fillMaxWidth(), height = 40.dp)
        }
    }
}

/**
 * 头像设置项
 * 用于设置页面中显示
 */
@Composable
fun AvatarSettingItem(
    title: String,
    avatarUrl: String?,
    defaultEmoji: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .tactileClickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(
            avatarUrl = avatarUrl,
            emoji = defaultEmoji,
            size = 48.dp,
            backgroundColor = MaterialTheme.colorScheme.primaryContainer
        )

        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = if (avatarUrl != null) "已自定义" else "使用默认",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = "编辑",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
