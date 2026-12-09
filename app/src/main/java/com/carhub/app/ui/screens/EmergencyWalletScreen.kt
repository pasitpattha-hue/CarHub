package com.carhub.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carhub.app.data.local.EmergencyDocEntity
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.ui.viewmodel.CarHubUiState

@Composable
fun EmergencyWalletScreen(
    state: CarHubUiState,
    onAddDoc: (EmergencyDocType, String, String, String, String, String) -> Unit,
    onDeleteDoc: (String) -> Unit,
) {
    val context = LocalContext.current
    var showAddDialog by remember { mutableStateOf(false) }
    var deletingDoc by remember { mutableStateOf<EmergencyDocEntity?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("2-Sec Offline Emergency Wallet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Always cached in Room DB for zero-signal roadside access", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = { showAddDialog = true }) {
                    Text("+ Doc")
                }
            }
        }

        items(state.emergencyDocs, key = { it.id }) { doc ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(doc.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(doc.docType.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { deletingDoc = doc }) {
                            Icon(Icons.Default.Delete, contentDescription = "ลบเอกสาร", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Doc/Policy #: ${doc.documentNumber}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text("Provider: ${doc.provider} • Expiry: ${doc.expiryDate}", style = MaterialTheme.typography.bodySmall)
                    if (doc.note.isNotBlank()) {
                        Text(doc.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (doc.hotlinePhone.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${doc.hotlinePhone}"))
                                runCatching { context.startActivity(dialIntent) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("1-Tap Dial Hotline: ${doc.hotlinePhone}")
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddEmergencyDocDialog(
            onDismiss = { showAddDialog = false },
            onSave = { type, title, num, provider, phone, expiry ->
                onAddDoc(type, title, num, provider, phone, expiry)
                showAddDialog = false
            },
        )
    }

    deletingDoc?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingDoc = null },
            title = { Text("ลบเอกสารฉุกเฉิน?") },
            text = { Text("ยืนยันลบ \"${target.title}\"?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteDoc(target.id)
                        deletingDoc = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ลบเอกสาร")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingDoc = null }) { Text("ยกเลิก") }
            },
        )
    }
}

@Composable
private fun AddEmergencyDocDialog(
    onDismiss: () -> Unit,
    onSave: (EmergencyDocType, String, String, String, String, String) -> Unit,
) {
    var docType by remember { mutableStateOf(EmergencyDocType.INSURANCE_CLASS1) }
    var title by remember { mutableStateOf("Motor Insurance Policy") }
    var docNum by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("1555") }
    var expiry by remember { mutableStateOf("2027-12-31") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Offline Emergency Doc") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EmergencyDocType.entries.forEach { type ->
                        FilterChip(selected = docType == type, onClick = { docType = type }, label = { Text(type.name) })
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                OutlinedTextField(value = docNum, onValueChange = { docNum = it }, label = { Text("Policy / License #") }, singleLine = true)
                OutlinedTextField(value = provider, onValueChange = { provider = it }, label = { Text("Provider / DLT") }, singleLine = true)
                OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Hotline Phone") }, singleLine = true)
                OutlinedTextField(value = expiry, onValueChange = { expiry = it }, label = { Text("Expiry (YYYY-MM-DD)") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { onSave(docType, title, docNum, provider, phone, expiry) }) { Text("Save Offline") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
