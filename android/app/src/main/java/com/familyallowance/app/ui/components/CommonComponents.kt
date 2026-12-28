package com.familyallowance.app.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.familyallowance.app.R
import com.familyallowance.app.data.local.FamilyConfigPort
import com.familyallowance.app.domain.math.MoneyFormatter
import com.familyallowance.app.domain.math.WeekDays
import com.familyallowance.app.domain.model.AvatarRecord
import com.familyallowance.app.ui.theme.NegativeRed
import com.familyallowance.app.ui.theme.PositiveGreen
import java.math.BigDecimal

@Composable
fun BalanceText(
    amount: BigDecimal,
    currencySymbol: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleLarge,
    showPlusForPositive: Boolean = false,
) {
    val color = when {
        amount < BigDecimal.ZERO -> NegativeRed
        showPlusForPositive && amount > BigDecimal.ZERO -> PositiveGreen
        else -> MaterialTheme.colorScheme.onSurface
    }
    Text(
        text = MoneyFormatter.format(amount, currencySymbol, showPlusForPositive),
        style = style.copy(fontWeight = FontWeight.Bold),
        color = color,
        modifier = modifier,
    )
}

@Composable
fun ChildAvatar(
    name: String,
    avatar: AvatarRecord?,
    size: Dp = 48.dp,
) {
    val context = LocalContext.current
    val bytes = remember(avatar?.avatarBase64) {
        avatar?.avatarBase64?.let {
            runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull()
        }
    }

    if (bytes != null) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(bytes)
                .memoryCacheKey("avatar_${avatar?.childId}_${avatar?.updatedAt}_${avatar?.avatarBase64?.hashCode()}")
                .crossfade(true)
                .build(),
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(CircleShape),
        )
    } else {
        val initial = name.trim().firstOrNull()?.uppercase() ?: "?"
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun dayShortLabel(isoDay: Int): String = when (WeekDays.normalizeIsoDay(isoDay)) {
    7 -> stringResource(R.string.day_sun)
    1 -> stringResource(R.string.day_mon)
    2 -> stringResource(R.string.day_tue)
    3 -> stringResource(R.string.day_wed)
    4 -> stringResource(R.string.day_thu)
    5 -> stringResource(R.string.day_fri)
    6 -> stringResource(R.string.day_sat)
    else -> stringResource(R.string.day_sun)
}

@Composable
fun QrCodeDialog(
    spreadsheetId: String,
    onDismiss: () -> Unit,
) {
    val qrBitmap = remember(spreadsheetId) {
        FamilyConfigPort.generateQrBitmap(FamilyConfigPort.buildQrPayload(spreadsheetId))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.show_qr_code)) },
        text = {
            Box(modifier = Modifier.padding(8.dp), contentAlignment = Alignment.Center) {
                Image(
                    bitmap = qrBitmap.asImageBitmap(),
                    contentDescription = spreadsheetId,
                    modifier = Modifier.size(220.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

fun openSpreadsheetInBrowser(context: Context, spreadsheetId: String) {
    val url = "https://docs.google.com/spreadsheets/d/$spreadsheetId/edit"
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }
}
