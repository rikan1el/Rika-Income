package ru.rikaniel.income

import android.app.DatePickerDialog
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale

private val Bg = Color(0xFF10110F)
private val Card = Color(0xFF151713)
private val Secondary = Color(0xFF191C18)
private val Accent = Color(0xFFC7F36B)
private val MainText = Color(0xFFF0F0E8)
private val Muted = Color(0xFFA4A79B)
private val Border = Color(0xFF30342B)

@Entity(tableName = "categories")
data class CategoryEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(
    tableName = "income",
    foreignKeys = [ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("categoryId"), Index("receivedAt")]
)
data class IncomeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: Long,
    val categoryId: Long?,
    val categoryName: String,
    val receivedAt: Long,
    val note: String = ""
)

@Dao
interface IncomeDao {
    @Query("SELECT * FROM income ORDER BY receivedAt DESC, id DESC")
    fun allIncome(): Flow<List<IncomeEntity>>
    @Query("SELECT * FROM categories ORDER BY name COLLATE NOCASE")
    fun categories(): Flow<List<CategoryEntity>>
    @Insert suspend fun addIncome(item: IncomeEntity)
    @Update suspend fun updateIncome(item: IncomeEntity)
    @Delete suspend fun deleteIncome(item: IncomeEntity)
    @Insert suspend fun addCategory(item: CategoryEntity)
    @Delete suspend fun deleteCategory(item: CategoryEntity)
}

@Database(entities = [IncomeEntity::class, CategoryEntity::class], version = 1, exportSchema = false)
abstract class RikaDb : RoomDatabase() {
    abstract fun dao(): IncomeDao
    companion object {
        @Volatile private var INSTANCE: RikaDb? = null
        fun get(context: android.content.Context): RikaDb = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, RikaDb::class.java, "rika_income.db").build().also { INSTANCE = it }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dao = RikaDb.get(this).dao()
        setContent { RikaApp(dao) }
    }
}

private enum class Tab { HOME, HISTORY, STATS, SETTINGS }

@Composable
fun RikaApp(dao: IncomeDao) {
    val scope = rememberCoroutineScope()
    val income by dao.allIncome().collectAsState(initial = emptyList())
    val categories by dao.categories().collectAsState(initial = emptyList())
    var tab by remember { mutableStateOf(Tab.HOME) }
    var editing by remember { mutableStateOf<IncomeEntity?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var showCategory by remember { mutableStateOf(false) }
    var selectedMonth by remember { mutableStateOf(YearMonth.now()) }

    LaunchedEffect(Unit) {
        if (categories.isEmpty()) {
            listOf("Лабораторная", "Курсовая", "Практическая", "Контрольная", "Другое")
                .forEach { dao.addCategory(CategoryEntity(name = it)) }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Bg, surface = Card, primary = Accent, onPrimary = Bg,
        onBackground = MainText, onSurface = MainText, secondary = Muted
    )) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Scaffold(
                containerColor = Bg,
                floatingActionButton = {
                    if (tab == Tab.HOME || tab == Tab.HISTORY) {
                        FloatingActionButton(onClick = { editing = null; showAdd = true }, containerColor = Accent, contentColor = Bg) {
                            Icon(Icons.Default.Add, contentDescription = "Добавить доход")
                        }
                    }
                },
                bottomBar = {
                    NavigationBar(containerColor = Secondary, contentColor = MainText) {
                        val items = listOf(
                            Triple(Tab.HOME, Icons.Default.Home, "Главная"),
                            Triple(Tab.HISTORY, Icons.Default.ReceiptLong, "История"),
                            Triple(Tab.STATS, Icons.Default.BarChart, "Статистика"),
                            Triple(Tab.SETTINGS, Icons.Default.Settings, "Настройки")
                        )
                        items.forEach { (key, icon, label) ->
                            NavigationBarItem(selected = tab == key, onClick = { tab = key },
                                icon = { Icon(icon, contentDescription = label) }, label = { Text(label, fontSize = 10.sp) },
                                colors = NavigationBarItemDefaults.colors(selectedIconColor = Accent, selectedTextColor = Accent,
                                    indicatorColor = Bg, unselectedIconColor = Muted, unselectedTextColor = Muted))
                        }
                    }
                }
            ) { padding ->
                when (tab) {
                    Tab.HOME -> HomeScreen(income, categories, selectedMonth, { selectedMonth = it }, { editing = null; showAdd = true }, Modifier.padding(padding))
                    Tab.HISTORY -> HistoryScreen(income, Modifier.padding(padding), onEdit = { editing = it; showAdd = true }, onDelete = { scope.launch { dao.deleteIncome(it) } })
                    Tab.STATS -> StatsScreen(income, Modifier.padding(padding))
                    Tab.SETTINGS -> SettingsScreen(categories, Modifier.padding(padding), onAdd = { showCategory = true }, onDelete = { scope.launch { dao.deleteCategory(it) } })
                }
            }
        }
    }

    if (showAdd) {
        IncomeDialog(editing, categories, onDismiss = { showAdd = false }, onSave = { item ->
            scope.launch { if (item.id == 0L) dao.addIncome(item) else dao.updateIncome(item) }
            showAdd = false
        })
    }
    if (showCategory) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { showCategory = false }, containerColor = Card,
            title = { Text("Новая категория", color = MainText) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Название") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { if (name.isNotBlank()) scope.launch { dao.addCategory(CategoryEntity(name = name.trim())) }; showCategory = false }) { Text("Добавить", color = Accent) } },
            dismissButton = { TextButton(onClick = { showCategory = false }) { Text("Отмена", color = Muted) } })
    }
}

@Composable
private fun PageTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = 18.dp)) {
        Text(title, color = MainText, fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
        if (subtitle != null) Text(subtitle, color = Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(Card, RoundedCornerShape(6.dp)).padding(16.dp), content = content)
}

@Composable
private fun HomeScreen(
    income: List<IncomeEntity>, categories: List<CategoryEntity>, month: YearMonth,
    onMonth: (YearMonth) -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier
) {
    val monthItems = income.filter { YearMonth.from(Instant.ofEpochMilli(it.receivedAt).atZone(ZoneId.systemDefault())) == month }
    val total = monthItems.sumOf { it.amount }
    val grouped = monthItems.groupBy { it.categoryName }.mapValues { e -> e.value.sumOf { it.amount } }.toList().sortedByDescending { it.second }
    val weekTotals = monthItems.groupBy {
        val d = Instant.ofEpochMilli(it.receivedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        d.with(WeekFields.of(Locale("ru")).dayOfWeek(), 1)
    }.mapValues { e -> e.value.sumOf { it.amount } }
    val best = weekTotals.maxByOrNull { it.value }
    val fmt = DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru")).withLocale(Locale("ru"))
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(top = 22.dp, bottom = 90.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("RIKA / INCOME", color = Accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Icon(Icons.Default.MoreHoriz, contentDescription = null, tint = Muted)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("МОЙ ДОХОД", color = Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onMonth(month.minusMonths(1)) }) { Text("‹", color = Accent, fontSize = 20.sp) }
                    Text(month.format(fmt).replaceFirstChar { it.uppercase() }, color = MainText, fontSize = 13.sp)
                    TextButton(onClick = { onMonth(month.plusMonths(1)) }) { Text("›", color = Accent, fontSize = 20.sp) }
                }
            }
            Text(money(total), color = MainText, fontSize = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-2).sp)
            Text("${monthItems.size} поступлений", color = Muted, fontSize = 12.sp)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Panel(Modifier.weight(1f)) {
                    Text("ЛУЧШАЯ НЕДЕЛЯ", color = Muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    Text(best?.value?.let(::money) ?: "—", color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(best?.key?.let { "${it.dayOfMonth} ${it.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale("ru"))}" } ?: "Пока нет данных", color = Muted, fontSize = 10.sp)
                }
                Panel(Modifier.weight(1f)) {
                    Text("СРЕДНИЙ ЧЕК", color = Muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    Text(if (monthItems.isEmpty()) "—" else money(total / monthItems.size), color = MainText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("За поступление", color = Muted, fontSize = 10.sp)
                }
            }
        }
        item {
            Panel {
                Text("ДОХОД ПО НЕДЕЛЯМ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(12.dp))
                val weeks = weekTotals.toList().sortedBy { it.first }
                val max = (weeks.maxOfOrNull { it.second } ?: 1L).coerceAtLeast(1L)
                weeks.forEach { (date, amount) ->
                    Column(Modifier.padding(bottom = 10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${date.dayOfMonth} ${date.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale("ru"))}", color = Muted, fontSize = 11.sp)
                            Text(money(amount), color = MainText, fontSize = 11.sp)
                        }
                        Spacer(Modifier.height(5.dp))
                        Box(Modifier.fillMaxWidth().height(5.dp).background(Border)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(amount.toFloat() / max).background(Accent))
                        }
                    }
                }
                if (weeks.isEmpty()) Text("Добавь первое поступление — здесь появится статистика.", color = Muted, fontSize = 12.sp)
            }
        }
        item {
            Panel {
                Text("ПО КАТЕГОРИЯМ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(10.dp))
                if (grouped.isEmpty()) Text("Пока нет поступлений за этот месяц.", color = Muted, fontSize = 12.sp)
                grouped.forEach { (name, amount) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(name, color = Muted, fontSize = 12.sp)
                        Text(money(amount), color = MainText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        item { TextButton(onClick = onAdd) { Text("+ Добавить доход", color = Accent) } }
    }
}

@Composable
private fun IncomeDialog(
    existing: IncomeEntity?, categories: List<CategoryEntity>,
    onDismiss: () -> Unit, onSave: (IncomeEntity) -> Unit
) {
    var amount by remember(existing) { mutableStateOf(existing?.amount?.toString() ?: "") }
    var categoryId by remember(existing) { mutableStateOf(existing?.categoryId ?: categories.firstOrNull()?.id) }
    var note by remember(existing) { mutableStateOf(existing?.note ?: "") }
    var date by remember(existing) { mutableStateOf(existing?.receivedAt ?: System.currentTimeMillis()) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val selectedName = categories.firstOrNull { it.id == categoryId }?.name ?: existing?.categoryName ?: "Другое"
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Card,
        title = { Text(if (existing == null) "Новый доход" else "Изменить доход", color = MainText) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = amount, onValueChange = { amount = it.filter(Char::isDigit) }, label = { Text("Сумма, ₽") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                Text("Категория", color = Muted, fontSize = 12.sp)
                var expanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { expanded = true }) { Text(selectedName, color = MainText); Icon(Icons.Default.ArrowDropDown, null) }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        categories.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, onClick = { categoryId = c.id; expanded = false }) }
                    }
                }
                OutlinedButton(onClick = {
                    val d = Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()).toLocalDate()
                    DatePickerDialog(context, { _, y, m, day ->
                        date = LocalDate.of(y, m + 1, day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }, d.year, d.monthValue - 1, d.dayOfMonth).show()
                }) { Icon(Icons.Default.CalendarMonth, null); Spacer(Modifier.width(8.dp)); Text(Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))) }
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Комментарий (необязательно)") })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = amount.toLongOrNull()
                if (value != null && value > 0) onSave(IncomeEntity(existing?.id ?: 0, value, categoryId, selectedName, date, note.trim()))
            }) { Text("Сохранить", color = Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = Muted) } }
    )
}

@Composable
private fun HistoryScreen(income: List<IncomeEntity>, modifier: Modifier = Modifier, onEdit: (IncomeEntity) -> Unit, onDelete: (IncomeEntity) -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("Все") }
    val filtered = income.filter { (query.isBlank() || it.categoryName.contains(query, true) || it.note.contains(query, true)) && (filter == "Все" || it.categoryName == filter) }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(top = 22.dp, bottom = 90.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PageTitle("История", "ВСЕ ПОСТУПЛЕНИЯ") }
        item { OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Поиск по категории или комментарию") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true) }
        items(filtered, key = { it.id }) { item ->
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.categoryName, color = MainText, fontWeight = FontWeight.SemiBold)
                        Text(Instant.ofEpochMilli(item.receivedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), color = Muted, fontSize = 11.sp)
                        if (item.note.isNotBlank()) Text(item.note, color = Muted, fontSize = 11.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("+${money(item.amount)}", color = Accent, fontWeight = FontWeight.Bold)
                        Row {
                            IconButton(onClick = { onEdit(item) }) { Icon(Icons.Default.Edit, null, tint = Muted) }
                            IconButton(onClick = { onDelete(item) }) { Icon(Icons.Default.DeleteOutline, null, tint = Muted) }
                        }
                    }
                }
            }
        }
        if (filtered.isEmpty()) item { Text("Записей пока нет.", color = Muted) }
    }
}


@Composable
private fun StatsScreen(income: List<IncomeEntity>, modifier: Modifier = Modifier) {
    val total = income.sumOf { it.amount }
    val byMonth = income.groupBy { YearMonth.from(Instant.ofEpochMilli(it.receivedAt).atZone(ZoneId.systemDefault())) }
        .mapValues { it.value.sumOf(IncomeEntity::amount) }.toList().sortedBy { it.first }.takeLast(6)
    val best = byMonth.maxByOrNull { it.second }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(top = 22.dp, bottom = 90.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { PageTitle("Статистика", "АНАЛИТИКА ЗА ВСЁ ВРЕМЯ") }
        item {
            Panel {
                Text("ВСЕГО ПОЛУЧЕНО", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text(money(total), color = Accent, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text("${income.size} поступлений", color = Muted, fontSize = 11.sp)
            }
        }
        item {
            Panel {
                Text("ДИНАМИКА ПО МЕСЯЦАМ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(14.dp))
                val max = (byMonth.maxOfOrNull { it.second } ?: 1L).coerceAtLeast(1L)
                Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                    byMonth.forEach { (month, amount) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                            Text(compact(amount), color = Muted, fontSize = 9.sp)
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.fillMaxWidth().fillMaxHeight((amount.toFloat() / max).coerceIn(0.04f, 1f)).background(Accent, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                            Spacer(Modifier.height(5.dp))
                            Text(month.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale("ru")), color = Muted, fontSize = 9.sp)
                        }
                    }
                }
            }
        }
        item {
            Panel {
                Text("РЕКОРДЫ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text("Самый прибыльный месяц", color = Muted, fontSize = 11.sp)
                Text(best?.let { "${it.first.month.getDisplayName(java.time.format.TextStyle.FULL, Locale("ru"))} — ${money(it.second)}" } ?: "—", color = MainText, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SettingsScreen(categories: List<CategoryEntity>, modifier: Modifier = Modifier, onAdd: () -> Unit, onDelete: (CategoryEntity) -> Unit) {
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(top = 22.dp, bottom = 90.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageTitle("Настройки", "RIKA / INCOME") }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("Категории дохода", color = MainText, fontWeight = FontWeight.SemiBold)
                        Text("Создавай и удаляй свои категории", color = Muted, fontSize = 11.sp)
                    }
                    TextButton(onClick = onAdd) { Text("+ Добавить", color = Accent) }
                }
                categories.forEach { c ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(c.name, color = MainText, fontSize = 13.sp)
                        IconButton(onClick = { onDelete(c) }) { Icon(Icons.Default.DeleteOutline, null, tint = Muted) }
                    }
                }
            }
        }
        item {
            Panel {
                Text("О ПРИЛОЖЕНИИ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text("Rika Income", color = MainText, fontWeight = FontWeight.Bold)
                Text("Версия 1.0.0 · Локальное хранение · Без аккаунта и облака", color = Muted, fontSize = 11.sp)
            }
        }
    }
}

private fun money(value: Long): String = "%,d ₽".format(Locale("ru", "RU"), value).replace(',', ' ')
private fun compact(value: Long): String = if (value >= 1000) "${value / 1000}к" else value.toString()
