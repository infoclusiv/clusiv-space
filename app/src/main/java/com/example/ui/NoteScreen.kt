package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.Note
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.util.DateFormatters
import com.example.util.ImageAttachmentHelper

@Composable
fun AddEditNoteScreen(
    note: Note?,
    onDismiss: () -> Unit,
    onSave: (title: String, content: String, category: String, imageUris: String) -> Unit
) {
    var title by rememberSaveable(note?.id) { mutableStateOf(note?.title ?: "") }
    var content by rememberSaveable(note?.id) { mutableStateOf(note?.content ?: "") }
    var category by rememberSaveable(note?.id) { mutableStateOf(note?.category ?: "General") }
    var encodedImages by rememberSaveable(note?.id) { mutableStateOf(note?.imageUris ?: "") }
    val imagePaths = remember(encodedImages) { ImageAttachmentHelper.parseImagePaths(encodedImages) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF7FF)),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Text(
                    text = if (note == null) "Nueva Nota" else "Editar Nota",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1D1B20),
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Título (opcional)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("note_title_input"),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("Categoría") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("note_category_input"),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Contenido de la nota") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 140.dp)
                        .testTag("note_content_input"),
                    shape = RoundedCornerShape(12.dp),
                    textStyle = LocalTextStyle.current.copy(lineHeight = 20.sp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                ImageAttachmentPickerSection(
                    imagePaths = imagePaths,
                    onImagesAdded = { added ->
                        encodedImages = ImageAttachmentHelper.encodeImagePaths(imagePaths + added)
                    },
                    onRemoveImage = { removed ->
                        encodedImages = ImageAttachmentHelper.encodeImagePaths(imagePaths - removed)
                    }
                )

                Spacer(modifier = Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancelar", color = Color(0xFF49454F))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onSave(title, content, category, encodedImages) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6750A4)),
                        modifier = Modifier.testTag("save_note_button")
                    ) {
                        Text("Guardar")
                    }
                }
            }
        }
    }
}

@Composable
fun NotesScreen(
    viewModel: NoteViewModel,
    onAddNoteClick: () -> Unit,
    onEditNoteClick: (Note) -> Unit
) {
    val notes by viewModel.allNotes.collectAsStateWithLifecycle()
    val categories by viewModel.allCategories.collectAsStateWithLifecycle()
    var selectedCategory by remember { mutableStateOf("Todas") }

    val selectedTabIndex = remember(selectedCategory, categories) {
        if (selectedCategory == "Todas") {
            0
        } else {
            val idx = categories.indexOf(selectedCategory)
            if (idx >= 0) idx + 1 else 0
        }
    }

    val filteredNotes = remember(notes, selectedCategory, selectedTabIndex) {
        if (selectedCategory == "Todas" || selectedTabIndex == 0) {
            notes
        } else {
            notes.filter { it.category == selectedCategory }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "MIS NOTAS",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF49454F),
            letterSpacing = 1.sp,
            modifier = Modifier.padding(start = 2.dp, bottom = 8.dp)
        )

        if (categories.isNotEmpty()) {
            ScrollableTabRow(
                selectedTabIndex = selectedTabIndex,
                edgePadding = 0.dp,
                containerColor = Color.Transparent,
                divider = {},
                indicator = { tabPositions ->
                    if (selectedTabIndex < tabPositions.size) {
                        TabRowDefaults.Indicator(
                            Modifier.tabIndicatorOffset(tabPositions[selectedTabIndex]),
                            color = Color(0xFF6750A4)
                        )
                    }
                }
            ) {
                Tab(
                    selected = selectedTabIndex == 0,
                    onClick = { selectedCategory = "Todas" },
                    text = { Text("Todas") }
                )
                categories.forEach { category ->
                    Tab(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        text = { Text(category) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (filteredNotes.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.Notes,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = Color(0xFFCAC4D0)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "No hay notas aquí.",
                        color = Color(0xFF49454F),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 104.dp)
            ) {
                items(
                    items = filteredNotes,
                    key = { it.id },
                    contentType = { "note_card" }
                ) { note ->
                    NoteCard(
                        note = note,
                        onClick = { onEditNoteClick(note) },
                        onDeleteClick = { viewModel.deleteNote(note) }
                    )
                }
            }
        }
    }
}

@Composable
fun NoteCard(note: Note, onClick: () -> Unit, onDeleteClick: () -> Unit) {
    val formattedDate = remember(note.createdAtMillis) {
        DateFormatters.formatDateTime(note.createdAtMillis)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFF3EDF7)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = note.title.ifBlank { "Sin título" },
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = Color(0xFF1D1B20),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDeleteClick) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Eliminar nota",
                        tint = Color(0xFFC62828),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (note.category.isNotBlank()) {
                Surface(
                    color = Color(0xFFD0BCFF).copy(alpha = 0.3f),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.padding(vertical = 4.dp)
                ) {
                    Text(
                        text = note.category,
                        fontSize = 10.sp,
                        color = Color(0xFF381E72),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = note.content,
                fontSize = 14.sp,
                color = Color(0xFF49454F),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (note.imageUris.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                ImageThumbnailsStrip(
                    encodedImageUris = note.imageUris,
                    thumbnailSize = 64
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = formattedDate,
                fontSize = 11.sp,
                color = Color(0xFF49454F).copy(alpha = 0.7f)
            )
        }
    }
}
