package dev.inkpad

import android.content.*
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.*

@Composable
fun MainActivity.Library() {
    var query by remember { mutableStateOf("") }
    var search by remember { mutableStateOf(false) }
    val all = remember(refresh) { db.books() }
    val found by
        produceState(emptySet<String>(), query, refresh) {
            value =
                if (query.isBlank()) emptySet()
                else withContext(Dispatchers.IO) { db.search(query) }
        }
    val books =
        if (query.isNotBlank()) all.filter { it.matches(query) || it.id in found }
        else all.filter { it.path.take(location.size) == location }
    val folders =
        books.mapNotNull { it.path.getOrNull(location.size) }.distinct().filter { it.isNotBlank() }
    BackHandler(location.isNotEmpty() || search) {
        if (search) {
            search = false
            query = ""
        } else location = location.dropLast(1)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 850.dp
        Row(Modifier.fillMaxSize()) {
            if (wide)
                Column(
                    Modifier.width(226.dp)
                        .fillMaxHeight()
                        .background(base)
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painterResource(R.drawable.logo),
                            null,
                            Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            tr("Конспекты", "Notes"),
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 20.sp,
                        )
                    }
                    Spacer(Modifier.height(15.dp))
                    Chip(tr("Библиотека", "Library"), location.isEmpty()) {
                        location = emptyList()
                        query = ""
                    }
                    Chip(tr("Импорт PDF", "Import PDF")) { importPdf(false) }
                    Chip(tr("Копии и обмен", "Backups & sync")) { dialog = "sync" }
                    Chip(tr("Настройки", "Settings")) { dialog = "settings" }
                    HorizontalDivider()
                    Text(
                        tr("ПРЕДМЕТЫ", "SUBJECTS"),
                        fontSize = 12.sp,
                        color = ink.copy(alpha = .6f),
                    )
                    all.map { it.subject }
                        .distinct()
                        .filter { it.isNotEmpty() }
                        .forEach { s ->
                            Chip(s, location.firstOrNull() == s) {
                                location = listOf(s)
                                query = ""
                            }
                        }
                }
            Column(Modifier.weight(1f).padding(if (wide) 28.dp else 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (location.isNotEmpty())
                        Btn(R.drawable.ic_arrowleft, tr("Назад", "Back")) {
                            location = location.dropLast(1)
                        }
                    Text(
                        location.lastOrNull() ?: tr("Библиотека", "Library"),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = if (wide) 32.sp else 21.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Btn(R.drawable.ic_search, tr("Поиск", "Search"), search) {
                        search = !search
                        query = ""
                    }
                    if (!wide) {
                        Btn(R.drawable.ic_import, "PDF") { importPdf(false) }
                        Btn(R.drawable.ic_cloud, tr("Копии", "Backup")) { dialog = "sync" }
                        Btn(R.drawable.ic_settings, tr("Настройки", "Settings")) {
                            dialog = "settings"
                        }
                    }
                    Button(
                        onClick = {
                            editBook = null
                            dialog = "book"
                        }
                    ) {
                        Icon(painterResource(R.drawable.ic_plus), tr("Создать", "Create"))
                        if (wide) Text(tr(" Тетрадь", " Notebook"))
                    }
                }
                if (search)
                    Field(query, tr("Название, тег или текст", "Name, tag or text")) { query = it }
                if (location.isNotEmpty())
                    Strip {
                        Chip("⌂") { location = emptyList() }
                        location.forEachIndexed { i, p ->
                            Chip(p) { location = location.take(i + 1) }
                        }
                    }
                if (folders.isNotEmpty() && query.isBlank())
                    Strip {
                        folders.forEach { p ->
                            Row(
                                Modifier.clip(RoundedCornerShape(14.dp))
                                    .background(base)
                                    .clickable { location = location + p }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(painterResource(R.drawable.ic_folder), null, tint = accent)
                                Text("  " + p, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                Spacer(Modifier.height(20.dp))
                Text(
                    if (query.isBlank()) tr("Тетради", "Notebooks")
                    else tr("Результаты", "Results"),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(14.dp))
                if (books.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_notebookpen),
                                null,
                                Modifier.size(64.dp),
                                tint = accent,
                            )
                            Text(
                                if (search) tr("Ничего не найдено", "No results")
                                else tr("Начните с первой тетради", "Start your first notebook"),
                                fontSize = 19.sp,
                            )
                            if (!search)
                                Chip(tr("Создать тетрадь", "New notebook"), true) {
                                    editBook = null
                                    dialog = "book"
                                }
                        }
                    }
                }
                LazyVerticalGrid(
                    GridCells.Adaptive(166.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    items(books, key = { it.id }) { b ->
                        val id = b.id.hashCode().and(3)
                        val cover =
                            listOf(accent, Color(0xfff5ad7a), Color(0xff266854), Color(0xffc4adff))[
                                id]
                        val fg =
                            if (id % 2 == 0 && !(dark && id == 0)) Color.White
                            else Color(0xff222941)
                        Column(Modifier.clickable { safe { open(b) } }) {
                            Box(
                                Modifier.fillMaxWidth()
                                    .height(208.dp)
                                    .clip(RoundedCornerShape(6.dp, 18.dp, 18.dp, 6.dp))
                                    .background(cover)
                            ) {
                                Canvas(Modifier.fillMaxSize()) {
                                    for (i in 0..25) {
                                        val path = androidx.compose.ui.graphics.Path()
                                        val w = size.width
                                        val h = size.height
                                        path.moveTo(-4f, h * (.38f + i * .018f))
                                        path.cubicTo(
                                            w * .42f,
                                            h * (1.23f + i * .01f),
                                            w * .58f,
                                            h * (.21f - i * .014f),
                                            w + 5,
                                            h * (.45f + i * .022f),
                                        )
                                        drawPath(
                                            path,
                                            fg.copy(.8f),
                                            style =
                                                androidx.compose.ui.graphics.drawscope.Stroke(
                                                    1.2.dp.toPx()
                                                ),
                                        )
                                    }
                                    drawRect(
                                        Color.Black.copy(.08f),
                                        size =
                                            androidx.compose.ui.geometry.Size(
                                                10.dp.toPx(),
                                                size.height,
                                            ),
                                    )
                                }
                                Text(
                                    b.subject.ifBlank { layoutName(b.layout) }.uppercase(),
                                    Modifier.padding(20.dp),
                                    color = fg,
                                    maxLines = 2,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    b.name,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    modifier = Modifier.weight(1f),
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Btn(R.drawable.ic_ellipsis, tr("Изменить", "Edit")) {
                                    editBook = b
                                    dialog = "book"
                                }
                            }
                            Text(
                                listOf(b.term, b.tags)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                fontSize = 13.sp,
                                color = ink.copy(.7f),
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MainActivity.BookDialog() {
    val old = editBook
    var b by remember {
        mutableStateOf(
            old
                ?: Book(
                    "",
                    location.getOrElse(0) { "" },
                    location.getOrElse(1) { "" },
                    location.drop(2).joinToString("/"),
                )
        )
    }
    Modal(tr("Тетрадь", "Notebook")) {
        Field(b.name, tr("Название", "Name")) { b = b.copy(name = it) }
        Field(b.subject, tr("Предмет", "Subject")) { b = b.copy(subject = it) }
        Field(b.term, tr("Семестр", "Semester")) { b = b.copy(term = it) }
        Field(b.folder, tr("Папки через /", "Folder / subfolder")) { b = b.copy(folder = it) }
        Field(b.tags, tr("Теги", "Tags")) { b = b.copy(tags = it) }
        Strip {
            Layout.entries.forEach { l ->
                Chip(layoutName(l), b.layout == l) { b = b.copy(layout = l) }
            }
        }
        Button(
            enabled = b.name.isNotBlank(),
            onClick = {
                safe {
                    val book =
                        b.copy(
                            subject = b.subject.ifBlank { tr("Общее", "General") },
                            term = b.term.ifBlank { tr("Без семестра", "Unsorted") },
                        )
                    if (old == null) db.create(book, listOf(Sheet())) else db.update(book)
                    refresh++
                    dialog = ""
                    if (old == null) open(book)
                }
            },
        ) {
            Text(tr("Сохранить", "Save"))
        }
        if (old != null) {
            Chip(tr("Резервная копия", "Back up")) { backup(old) }
            Chip(tr("Удалить", "Delete")) { dialog = "deleteBook" }
        }
    }
}
