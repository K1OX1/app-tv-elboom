package cl.elboomlicanray.tvlauncher.presentation.modals.setup

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import cl.elboomlicanray.tvlauncher.data.helper.ConnectedTvInput
import cl.elboomlicanray.tvlauncher.data.helper.TvInputSourceHelper
import cl.elboomlicanray.tvlauncher.presentation.components.TvIcon
import cl.elboomlicanray.tvlauncher.presentation.home.ActivityDialog as Dialog
import cl.elboomlicanray.tvlauncher.presentation.theme.TvTokens

/**
 * Selector de Fuentes Externas Conectadas (HDMI / Consolas / Dispositivos).
 * Muestra exclusivamente las fuentes que tienen señal o cable conectado actualmente.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HdmiSourcesDialog(
    connectedInputs: List<ConnectedTvInput>,
    onSelectInput: (ConnectedTvInput) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val initialFocus = remember { FocusRequester() }

    LaunchedEffect(connectedInputs.size) {
        onRefresh()
        try {
            initialFocus.requestFocus()
        } catch (_: Exception) {}
    }

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .width(720.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF7070D19))
                .border(1.5.dp, TvTokens.CyanNeon.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                .padding(horizontal = 28.dp, vertical = 22.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvIcon(name = "hdmi", size = 22.dp, color = TvTokens.CyanNeon)
                        Column {
                            Text(
                                text = "Fuentes Conectadas (HDMI / AV)",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "Solo se muestran puertos con consola o dispositivo conectado",
                                fontSize = 11.5.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (connectedInputs.isNotEmpty()) Color(0xFF10B981).copy(alpha = 0.20f)
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (connectedInputs.isNotEmpty()) "${connectedInputs.size} detectada(s)" else "0 conectadas",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (connectedInputs.isNotEmpty()) Color(0xFF34D399) else Color(0xFF94A3B8)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (connectedInputs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF0E1729))
                            .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(16.dp))
                            .padding(22.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "No hay dispositivos externos detectados en este momento",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "Si un huésped conecta una PlayStation, Xbox o notebook al puerto HDMI de la TV y enciende la consola, aparecerá automáticamente aquí.",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8),
                                lineHeight = 17.sp
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(connectedInputs, key = { _, item -> item.inputId }) { idx, input ->
                            val interaction = remember { MutableInteractionSource() }
                            val isFocused by interaction.collectIsFocusedAsState()
                            val mod = if (idx == 0) Modifier.focusRequester(initialFocus) else Modifier

                            Row(
                                modifier = mod
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isFocused) Color(0xFF0E3A5D) else Color(0xFF0E1729))
                                    .border(
                                        width = if (isFocused) 2.dp else 1.dp,
                                        color = if (isFocused) TvTokens.CyanNeon else Color(0x26FFFFFF),
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    .clickable(interactionSource = interaction, indication = null) {
                                        onSelectInput(input)
                                    }
                                    .focusable(interactionSource = interaction)
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    TvIcon(
                                        name = "hdmi",
                                        size = 20.dp,
                                        color = if (isFocused) TvTokens.CyanNeon else Color(0xFF38BDF8)
                                    )
                                    Column {
                                        Text(
                                            text = input.label,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${input.typeLabel} · ${input.stateLabel}",
                                            fontSize = 11.5.sp,
                                            color = if (input.isActivelyConnected) Color(0xFF34D399) else Color(0xFFFBBF24)
                                        )
                                    }
                                }

                                Text(
                                    text = "Cambiar →",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isFocused) TvTokens.CyanNeon else Color(0xFFCBD5E1)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            if (!TvInputSourceHelper.openSystemInputPicker(context)) {
                                Toast.makeText(
                                    context,
                                    "En TV Box externas, usa el botón 'Source / Input' del control del televisor.",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                onDismiss()
                            }
                        },
                        colors = ButtonDefaults.colors(
                            focusedContainerColor = TvTokens.CyanBrand,
                            focusedContentColor = Color.Black,
                            containerColor = Color(0xFF111A2C)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Selector del TV",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            softWrap = false,
                            maxLines = 1
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                onRefresh()
                                Toast.makeText(context, "Buscando fuentes conectadas...", Toast.LENGTH_SHORT).show()
                            },
                            colors = ButtonDefaults.colors(
                                focusedContainerColor = TvTokens.CyanBrand,
                                focusedContentColor = Color.Black,
                                containerColor = Color(0xFF111A2C)
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "Actualizar",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                softWrap = false,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = onDismiss,
                            modifier = if (connectedInputs.isEmpty()) Modifier.focusRequester(initialFocus) else Modifier,
                            colors = ButtonDefaults.colors(
                                focusedContainerColor = TvTokens.CyanBrand,
                                focusedContentColor = Color.Black,
                                containerColor = Color(0xFF1E293B)
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "✕ Cerrar",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                softWrap = false,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
