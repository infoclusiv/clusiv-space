package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.util.ImageAttachmentHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun ImageAttachmentPickerSection(
    imagePaths: List<String>,
    onImagesAdded: (List<String>) -> Unit,
    onRemoveImage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { ImageAttachmentHelper.getImageLoader(context) }
    val thumbnailSizePx = with(LocalDensity.current) { 88.dp.roundToPx() }
    val scope = rememberCoroutineScope()
    var isProcessingImages by remember { mutableStateOf(false) }
    var previewImagePath by remember { mutableStateOf<String?>(null) }
    var pendingCameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris ->
        if (uris.isNotEmpty()) {
            isProcessingImages = true
            scope.launch {
                val copiedPaths = uris.map { uri ->
                    async(Dispatchers.IO) {
                        ImageAttachmentHelper.copyUriToInternalStorage(context, uri)
                    }
                }.awaitAll().filterNotNull()
                isProcessingImages = false
                if (copiedPaths.isNotEmpty()) {
                    onImagesAdded(copiedPaths)
                } else {
                    Toast.makeText(context, "No se pudo adjuntar la imagen seleccionada.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val path = pendingCameraFilePath
        pendingCameraFilePath = null
        if (success && path != null) {
            isProcessingImages = true
            scope.launch {
                val file = File(path)
                if (file.exists() && file.length() > 0L) {
                    val compressed = ImageAttachmentHelper.compressCameraImageIfNeeded(path)
                    onImagesAdded(listOf(compressed))
                } else {
                    file.delete()
                }
                isProcessingImages = false
            }
        } else if (path != null) {
            File(path).delete()
        }
    }

    val launchCamera: () -> Unit = {
        try {
            val (file, uri) = ImageAttachmentHelper.createCameraImageFile(context)
            pendingCameraFilePath = file.absolutePath
            takePictureLauncher.launch(uri)
        } catch (_: Exception) {
            pendingCameraFilePath = null
            Toast.makeText(context, "No se pudo abrir la cámara en este dispositivo.", Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            launchCamera()
        } else {
            Toast.makeText(
                context,
                "Se requiere permiso de cámara para tomar y adjuntar una foto.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Imágenes adjuntas${if (imagePaths.isNotEmpty()) " (${imagePaths.size})" else ""}:",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1D1B20).copy(alpha = 0.6f)
            )
            if (isProcessingImages) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color(0xFF6750A4)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("attach_gallery_button"),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color(0xFFD0BCFF)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFFF3EDF7),
                    contentColor = Color(0xFF21005D)
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PhotoLibrary,
                    contentDescription = "Adjuntar desde galería",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Galería",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            OutlinedButton(
                onClick = {
                    val hasPermission = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasPermission) {
                        launchCamera()
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("attach_camera_button"),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color(0xFFD0BCFF)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFFEADDFF),
                    contentColor = Color(0xFF21005D)
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PhotoCamera,
                    contentDescription = "Tomar foto con la cámara",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Tomar foto",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (imagePaths.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("attached_images_preview_row"),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    items = imagePaths,
                    key = { it },
                    contentType = { "picker_thumbnail" }
                ) { path ->
                    val request = remember(path, thumbnailSizePx) {
                        ImageRequest.Builder(context)
                            .data(ImageAttachmentHelper.toCoilModel(path))
                            .size(thumbnailSizePx)
                            .build()
                    }
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFEDE7F6))
                            .clickable { previewImagePath = path }
                    ) {
                        AsyncImage(
                            model = request,
                            imageLoader = imageLoader,
                            contentDescription = "Imagen adjunta",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )

                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(4.dp)
                                .size(22.dp)
                                .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ZoomIn,
                                contentDescription = "Ampliar imagen",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(24.dp)
                                .background(Color(0xFFC62828), CircleShape)
                                .clickable { onRemoveImage(path) }
                                .testTag("remove_attached_image_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Quitar imagen",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    previewImagePath?.let { path ->
        ImagePreviewDialog(
            imagePath = path,
            onDismiss = { previewImagePath = null }
        )
    }
}

@Composable
fun ImageThumbnailsStrip(
    encodedImageUris: String,
    modifier: Modifier = Modifier,
    thumbnailSize: Int = 56
) {
    val imagePaths = remember(encodedImageUris) {
        ImageAttachmentHelper.parseImagePaths(encodedImageUris)
    }
    if (imagePaths.isEmpty()) return

    val context = LocalContext.current
    val imageLoader = remember(context) { ImageAttachmentHelper.getImageLoader(context) }
    val thumbnailSizePx = with(LocalDensity.current) { thumbnailSize.dp.roundToPx() }
    var previewImagePath by remember { mutableStateOf<String?>(null) }

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(
            items = imagePaths,
            key = { it },
            contentType = { "strip_thumbnail" }
        ) { path ->
            val request = remember(path, thumbnailSizePx) {
                ImageRequest.Builder(context)
                    .data(ImageAttachmentHelper.toCoilModel(path))
                    .size(thumbnailSizePx)
                    .build()
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFFD0BCFF)),
                color = Color(0xFFEDE7F6),
                modifier = Modifier
                    .size(thumbnailSize.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { previewImagePath = path }
            ) {
                AsyncImage(
                    model = request,
                    imageLoader = imageLoader,
                    contentDescription = "Foto adjunta",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    previewImagePath?.let { path ->
        ImagePreviewDialog(
            imagePath = path,
            onDismiss = { previewImagePath = null }
        )
    }
}

@Composable
fun ImagePreviewDialog(
    imagePath: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { ImageAttachmentHelper.getImageLoader(context) }
    val request = remember(imagePath) {
        ImageRequest.Builder(context)
            .data(ImageAttachmentHelper.toCoilModel(imagePath))
            .build()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .clickable { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = "Vista previa de imagen adjunta",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.85f)
                    .padding(16.dp)
            )

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(16.dp)
                    .size(48.dp)
                    .background(Color.White.copy(alpha = 0.2f), CircleShape)
                    .testTag("close_image_preview_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Cerrar vista previa",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}
