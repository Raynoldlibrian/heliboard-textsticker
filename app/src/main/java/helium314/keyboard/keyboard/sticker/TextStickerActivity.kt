// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.sticker

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PlatformImeOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.core.content.edit
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Transparent overlay activity shown above HeliBoard so the user can type with the full
 * HeliBoard keyboard (autocorrect, Bahasa Indonesia, swipe, emoji, numbers) while crafting
 * and previewing a text sticker, then send it directly to the host chat app.
 */
class TextStickerActivity : ComponentActivity() {
    private var sentStickerPath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        KeyboardSwitcher.getInstance().resetKeyboardStateToAlphabet()

        val prefs = prefs()
        val savedStyleIndex = prefs.getInt(PREF_STYLE_INDEX, 0).coerceIn(0, StickerStyle.entries.lastIndex)
        val savedColorIndex = prefs.getInt(PREF_COLOR_INDEX, 0).coerceIn(0, TextSticker.colorSwatches.lastIndex)

        setContent {
            TextStickerOverlay(
                initialStyleIndex = savedStyleIndex,
                initialColorIndex = savedColorIndex,
                onDismiss = { finish() },
                onSend = { bitmap, styleIdx, colorIdx ->
                    prefs.edit {
                        putInt(PREF_STYLE_INDEX, styleIdx)
                        putInt(PREF_COLOR_INDEX, colorIdx)
                    }
                    val file = withContext(Dispatchers.IO) {
                        TextSticker.saveWebp(this@TextStickerActivity, bitmap)
                    }
                    sentStickerPath = file.absolutePath
                    finish()
                },
            )
        }
    }

    override fun onStop() {
        val intent = Intent(TEXT_STICKER_DONE_ACTION).setPackage(packageName)
        sentStickerPath?.let { intent.putExtra(EXTRA_STICKER_PATH, it) }
        sendBroadcast(intent)
        super.onStop()
    }

    @Composable
    private fun TextStickerOverlay(
        initialStyleIndex: Int,
        initialColorIndex: Int,
        onDismiss: () -> Unit,
        onSend: suspend (Bitmap, Int, Int) -> Unit,
    ) {
        val colors = Settings.getValues().mColors
        val bgColor = Color(colors.get(ColorType.MAIN_BACKGROUND))
        val keyBgColor = Color(colors.get(ColorType.KEY_BACKGROUND))
        val textColor = Color(colors.get(ColorType.KEY_TEXT))
        val accentColor = Color(colors.get(ColorType.ACTION_KEY_BACKGROUND))

        var text by remember { mutableStateOf("") }
        var styleIndex by remember { mutableIntStateOf(initialStyleIndex) }
        var colorIndex by remember { mutableIntStateOf(initialColorIndex) }
        var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
        var isSending by remember { mutableStateOf(false) }

        val focusRequester = remember { FocusRequester() }
        val scope = rememberCoroutineScope()

        val selectedStyle = StickerStyle.entries[styleIndex]
        val selectedColor = TextSticker.colorSwatches[colorIndex]

        LaunchedEffect(text, styleIndex, colorIndex) {
            if (text.isBlank()) {
                previewBitmap = null
                return@LaunchedEffect
            }
            delay(50)
            val rendered = withContext(Dispatchers.Default) {
                TextSticker.render(this@TextStickerActivity, text, selectedStyle, selectedColor)
            }
            previewBitmap = rendered
        }

        LaunchedEffect(Unit) {
            delay(80)
            focusRequester.requestFocus()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x80000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = bgColor,
                shadowElevation = 8.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Header row: Back + Title + Send
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_back),
                                contentDescription = stringResource(R.string.spoken_description_action_previous),
                                tint = textColor,
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.text_sticker),
                            color = textColor,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val bmp = previewBitmap ?: return@Button
                                if (isSending) return@Button
                                isSending = true
                                scope.launch {
                                    onSend(bmp, styleIndex, colorIndex)
                                }
                            },
                            enabled = previewBitmap != null && !isSending,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentColor,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.text_sticker_send),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    // Live Sticker Preview
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(132.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(keyBgColor.copy(alpha = 0.55f))
                            .border(1.dp, textColor.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = previewBitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = stringResource(R.string.text_sticker),
                                modifier = Modifier
                                    .size(124.dp)
                                    .clickable {
                                        if (!isSending) {
                                            isSending = true
                                            scope.launch {
                                                onSend(bmp, styleIndex, colorIndex)
                                            }
                                        }
                                    },
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.text_sticker_preview_hint),
                                color = textColor.copy(alpha = 0.55f),
                                fontSize = 13.sp,
                            )
                        }
                    }

                    // Style Preset Chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StickerStyle.entries.forEachIndexed { idx, preset ->
                            val selected = idx == styleIndex
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (selected) accentColor else keyBgColor
                                    )
                                    .clickable { styleIndex = idx }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = preset.label,
                                    color = if (selected) Color.White else textColor,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }

                    // Text Color Swatches
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.text_sticker_color),
                            color = textColor.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                        )
                        TextSticker.colorSwatches.forEachIndexed { idx, swatchColor ->
                            val selected = idx == colorIndex
                            val displayColor = Color(swatchColor ?: selectedStyle.fillColor)
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(displayColor)
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) accentColor else textColor.copy(alpha = 0.35f),
                                        shape = CircleShape,
                                    )
                                    .clickable { colorIndex = idx },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (swatchColor == null) {
                                    Text(
                                        text = "A",
                                        color = if (selectedStyle == StickerStyle.MEME) Color.Black else Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    // Dedicated Text Input Box (uses full HeliBoard keyboard!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(keyBgColor)
                            .border(1.dp, textColor.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.text_sticker_input_hint),
                                    color = textColor.copy(alpha = 0.45f),
                                    fontSize = 15.sp,
                                )
                            }
                            BasicTextField(
                                value = text,
                                onValueChange = { text = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester),
                                textStyle = TextStyle(
                                    color = textColor,
                                    fontSize = 15.sp,
                                ),
                                maxLines = 3,
                                cursorBrush = SolidColor(accentColor),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                    keyboardType = KeyboardType.Text,
                                    platformImeOptions = PlatformImeOptions(PRIVATE_IME_OPTION),
                                ),
                            )
                        }
                        if (text.isNotEmpty()) {
                            IconButton(
                                onClick = { text = "" },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = stringResource(android.R.string.cancel),
                                    tint = textColor.copy(alpha = 0.7f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val TEXT_STICKER_DONE_ACTION = "helium314.keyboard.TEXT_STICKER_DONE"
        const val EXTRA_STICKER_PATH = "STICKER_PATH"
        const val PRIVATE_IME_OPTION = "helium314.keyboard.text_sticker_input"
        private const val PREF_STYLE_INDEX = "text_sticker_style_index"
        private const val PREF_COLOR_INDEX = "text_sticker_color_index"

        fun isTextStickerEditor(editorInfo: EditorInfo?): Boolean =
            editorInfo?.privateImeOptions?.contains(PRIVATE_IME_OPTION) == true
    }
}
