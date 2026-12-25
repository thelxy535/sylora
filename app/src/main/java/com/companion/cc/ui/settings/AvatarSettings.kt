package com.companion.cc.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import com.companion.cc.ui.components.Avatar
import com.companion.cc.ui.components.V9PMActionButton
import com.companion.cc.ui.components.V9PMDialogSurface
import com.companion.cc.ui.components.V9PMIconButton
import com.companion.cc.ui.theme.tactileClickable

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

    // 图片选择器
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            onAvatarSelected(uri)
        }
    }

    // 拍照
    var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        if (success && photoUri != null) {
            onAvatarSelected(photoUri)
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

    V9PMDialogSurface(onDismissRequest = onDismiss) {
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
                V9PMIconButton(Icons.Default.Close, "关闭", onDismiss, size = 48.dp, iconSize = 18.dp)
            }

            Avatar(
                avatarUrl = currentAvatarUrl,
                emoji = null,
                size = 120.dp,
                backgroundColor = MaterialTheme.colorScheme.primaryContainer
            )

            error?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
            V9PMActionButton(
                label = "相册",
                icon = Icons.Default.Photo,
                onClick = { launchPicker { imagePickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
            )
            V9PMActionButton(
                label = "拍照",
                icon = Icons.Default.CameraAlt,
                onClick = ::startCamera,
                enabled = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
            )

            if (currentAvatarUrl != null) {
                V9PMActionButton(
                    label = "清除头像",
                    onClick = {
                        onClearAvatar()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    destructive = true,
                    height = 44.dp
                )
            }

            V9PMActionButton(label = "取消", onClick = onDismiss, modifier = Modifier.fillMaxWidth(), height = 40.dp)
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
