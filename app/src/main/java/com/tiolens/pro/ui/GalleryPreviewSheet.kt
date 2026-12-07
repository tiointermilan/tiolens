package com.tiolens.pro.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.tiolens.pro.model.CapturedMediaItem

@Composable
fun GalleryPreviewThumbnail(
    item: CapturedMediaItem?,
    onClick: () -> Unit
) {
    val context = LocalContext.current

    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.DarkGray)
            .clickable {
                if (item != null) {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(item.uri, if (item.isVideo) "video/*" else "image/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(intent)
                    } catch (_: Exception) {
                    }
                }
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        if (item != null) {
            AsyncImage(
                model = item.uri,
                contentDescription = "Thumbnail Galeri",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            if (item.isVideo) {
                Text(
                    text = "▶",
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                )
            }
        }
    }
}
