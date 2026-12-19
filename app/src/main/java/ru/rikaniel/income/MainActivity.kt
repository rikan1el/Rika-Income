package ru.rikaniel.income

import android.app.DatePickerDialog
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

private val Bg = Color(0xFF10110F)
private val Card = Color(0xFF151713)
private val Secondary = Color(0xFF191C18)
private val Accent = Color(0xFFC7F36B)
private val MainText = Color(0xFFF0F0E8)
private val Muted = Color(0xFFA4A79B)
private val Border = Color(0xFF30342B)

@Entity(tableName = "categories")
data class CategoryEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(tableName = "orders", indices = [Index("status"), Index("createdAt")])
data class OrderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val customer: String = "",
    val amount: Long,
    val deadline: Long? = null,
    val status: String = "Новый",
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val incomeId: Long? = null
)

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
    @Query("SELECT * FROM orders ORDER BY createdAt DESC, id DESC")
    fun allOrders(): Flow<List<OrderEntity>>
    @Insert suspend fun addIncome(item: IncomeEntity): Long
    @Insert suspend fun addOrder(item: OrderEntity): Long
    @Update suspend fun updateOrder(item: OrderEntity)
    @Delete suspend fun deleteOrder(item: OrderEntity)
    @Query("SELECT COUNT(*) FROM categories") suspend fun categoryCount(): Int
    @Query("UPDATE income SET categoryId = (SELECT MIN(c2.id) FROM categories c2 WHERE LOWER(TRIM(c2.name)) = (SELECT LOWER(TRIM(c3.name)) FROM categories c3 WHERE c3.id = income.categoryId)) WHERE categoryId IN (SELECT id FROM categories WHERE id NOT IN (SELECT MIN(id) FROM categories GROUP BY LOWER(TRIM(name))))")
    suspend fun remapDuplicateCategoryReferences()
    @Query("DELETE FROM categories WHERE id NOT IN (SELECT MIN(id) FROM categories GROUP BY LOWER(TRIM(name)))")
    suspend fun removeDuplicateCategories()
    @Transaction
    suspend fun initializeCategories() {
        remapDuplicateCategoryReferences()
        removeDuplicateCategories()
        if (categoryCount() == 0) {
            listOf("Лабораторная", "Курсовая", "Практическая", "Контрольная", "Другое")
                .forEach { addCategory(CategoryEntity(name = it)) }
        }
    }
    @Transaction
    suspend fun markOrderPaid(order: OrderEntity) {
        if (order.incomeId == null) {
            val incomeId = addIncome(IncomeEntity(
                amount = order.amount, categoryId = null, categoryName = "Заказ",
                receivedAt = System.currentTimeMillis(),
                note = (order.title + if (order.customer.isNotBlank()) " · " + order.customer else "")
                    .take(2000)
            ))
            updateOrder(order.copy(status = "Оплачен", incomeId = incomeId))
        } else {
            updateOrder(order.copy(status = "Оплачен"))
        }
    }
    @Update suspend fun updateIncome(item: IncomeEntity)
    @Delete suspend fun deleteIncome(item: IncomeEntity)
    @Insert suspend fun addCategory(item: CategoryEntity)
    @Delete suspend fun deleteCategory(item: CategoryEntity)
    @Query("DELETE FROM income") suspend fun clearIncome()
    @Query("DELETE FROM categories") suspend fun clearCategories()
    @Query("DELETE FROM orders") suspend fun clearOrders()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreOrders(items: List<OrderEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreIncome(items: List<IncomeEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun restoreCategories(items: List<CategoryEntity>)

    @Transaction
    suspend fun replaceAllData(newCategories: List<CategoryEntity>, newIncome: List<IncomeEntity>, newOrders: List<OrderEntity>) {
        clearOrders()
        clearIncome()
        clearCategories()
        if (newCategories.isNotEmpty()) restoreCategories(newCategories)
        if (newIncome.isNotEmpty()) restoreIncome(newIncome)
        if (newOrders.isNotEmpty()) restoreOrders(newOrders)
    }
}

@Database(entities = [IncomeEntity::class, CategoryEntity::class, OrderEntity::class], version = 2, exportSchema = false)
abstract class RikaDb : RoomDatabase() {
    abstract fun dao(): IncomeDao
    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS orders (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, customer TEXT NOT NULL, amount INTEGER NOT NULL, deadline INTEGER, status TEXT NOT NULL, note TEXT NOT NULL, createdAt INTEGER NOT NULL, incomeId INTEGER)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_orders_status ON orders(status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_orders_createdAt ON orders(createdAt)")
                db.execSQL("UPDATE income SET categoryId = (SELECT MIN(c2.id) FROM categories c2 WHERE LOWER(TRIM(c2.name)) = (SELECT LOWER(TRIM(c3.name)) FROM categories c3 WHERE c3.id = income.categoryId)) WHERE categoryId IN (SELECT id FROM categories WHERE id NOT IN (SELECT MIN(id) FROM categories GROUP BY LOWER(TRIM(name))))")
                db.execSQL("DELETE FROM categories WHERE id NOT IN (SELECT MIN(id) FROM categories GROUP BY LOWER(TRIM(name)))")
            }
        }
        @Volatile private var INSTANCE: RikaDb? = null
        fun get(context: android.content.Context): RikaDb = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, RikaDb::class.java, "rika_income.db")
                .addMigrations(MIGRATION_1_2).build().also { INSTANCE = it }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dao = RikaDb.get(this).dao()
        setContent { RikaApp(dao, applicationContext) }
    }
}

private enum class Tab { HOME, HISTORY, ORDERS, STATS, SETTINGS }

@Composable
fun RikaApp(dao: IncomeDao, appContext: android.content.Context) {
    val scope = rememberCoroutineScope()
    val income by dao.allIncome().collectAsState(initial = emptyList())
    val categories by dao.categories().collectAsState(initial = emptyList())
    val orders by dao.allOrders().collectAsState(initial = emptyList())
    var tab by remember { mutableStateOf(Tab.HOME) }
    var editing by remember { mutableStateOf<IncomeEntity?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var showCategory by remember { mutableStateOf(false) }
    var editingOrder by remember { mutableStateOf<OrderEntity?>(null) }
    var showOrderDialog by remember { mutableStateOf(false) }
    var selectedMonth by remember { mutableStateOf(YearMonth.now()) }
    val preferences = remember { appContext.getSharedPreferences("rika_income_prefs", android.content.Context.MODE_PRIVATE) }
    var monthlyGoal by remember { mutableLongStateOf(preferences.getLong("monthly_goal", 0L)) }

    var snackbarMessage by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingImport by remember { mutableStateOf<BackupData?>(null) }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let {
            snackbarHostState.showSnackbar(it)
            snackbarMessage = null
        }
    }

    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                val root = JSONObject()
                root.put("format", "rika-income-backup")
                root.put("version", 2)
                root.put("monthlyGoal", monthlyGoal)
                val categoryArray = JSONArray()
                categories.forEach { c -> categoryArray.put(JSONObject().put("id", c.id).put("name", c.name)) }
                val incomeArray = JSONArray()
                income.forEach { item ->
                    incomeArray.put(JSONObject().put("id", item.id).put("amount", item.amount)
                        .put("categoryId", item.categoryId ?: JSONObject.NULL).put("categoryName", item.categoryName)
                        .put("receivedAt", item.receivedAt).put("note", item.note))
                }
                val orderArray = JSONArray()
                orders.forEach { order ->
                    orderArray.put(JSONObject().put("id", order.id).put("title", order.title)
                        .put("customer", order.customer).put("amount", order.amount)
                        .put("deadline", order.deadline ?: JSONObject.NULL).put("status", order.status)
                        .put("note", order.note).put("createdAt", order.createdAt)
                        .put("incomeId", order.incomeId ?: JSONObject.NULL))
                }
                root.put("categories", categoryArray)
                root.put("income", incomeArray)
                root.put("orders", orderArray)
                val output = appContext.contentResolver.openOutputStream(uri) ?: error("Не удалось открыть файл для записи")
                output.bufferedWriter().use { it.write(root.toString(2)) }
            }.onSuccess {
                snackbarMessage = "Резервная копия сохранена"
            }.onFailure {
                snackbarMessage = "Не удалось сохранить копию: " + (it.message ?: "ошибка файла")
            }
        }
    }

    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val raw = appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Не удалось прочитать файл")
                parseBackup(raw)
            }.onSuccess { pendingImport = it }
                .onFailure { snackbarMessage = "Импорт не выполнен: " + (it.message ?: "неверный файл") }
        }
    }
    LaunchedEffect(Unit) { runCatching { dao.initializeCategories() } }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Bg, surface = Card, primary = Accent, onPrimary = Bg,
        onBackground = MainText, onSurface = MainText, secondary = Muted
    )) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Scaffold(
                containerColor = Bg,
                snackbarHost = { SnackbarHost(snackbarHostState) },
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
                            Triple(Tab.ORDERS, Icons.Default.WorkOutline, "Заказы"),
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
                    Tab.HOME -> HomeScreen(income, categories, selectedMonth, monthlyGoal,
                        onMonth = { selectedMonth = it },
                        onAdd = { editing = null; showAdd = true },
                        onEdit = { editing = it; showAdd = true },
                        onHistory = { tab = Tab.HISTORY },
                        modifier = Modifier.padding(padding))
                    Tab.HISTORY -> HistoryScreen(income, categories, Modifier.padding(padding), onEdit = { editing = it; showAdd = true }, onDelete = { item ->
                        scope.launch {
                            runCatching { dao.deleteIncome(item) }
                                .onFailure { snackbarMessage = "Не удалось удалить поступление: " + (it.message ?: "ошибка базы данных") }
                        }
                    })
                    Tab.ORDERS -> OrdersScreen(
                        orders = orders,
                        onAdd = { editingOrder = null; showOrderDialog = true },
                        onEdit = { editingOrder = it; showOrderDialog = true },
                        onStatus = { order, status ->
                            scope.launch {
                                runCatching {
                                    if (status == "Оплачен") dao.markOrderPaid(order)
                                    else dao.updateOrder(order.copy(status = status))
                                }.onFailure { snackbarMessage = "Не удалось обновить заказ: " + (it.message ?: "ошибка базы данных") }
                            }
                        },
                        onDelete = { order -> scope.launch { runCatching { dao.deleteOrder(order) }
                            .onFailure { snackbarMessage = "Не удалось удалить заказ" } } },
                        modifier = Modifier.padding(padding)
                    )
                    Tab.STATS -> StatsScreen(income, Modifier.padding(padding))
                    Tab.SETTINGS -> SettingsScreen(categories, monthlyGoal, Modifier.padding(padding), onAdd = { showCategory = true }, onDelete = { category ->
                        if (categories.size > 1) scope.launch {
                            runCatching { dao.deleteCategory(category) }
                                .onFailure { snackbarMessage = "Не удалось удалить категорию: " + (it.message ?: "ошибка базы данных") }
                        }
                    }, onSaveGoal = { monthlyGoal = it; preferences.edit().putLong("monthly_goal", it).apply() }, onExport = { exportBackup.launch("rika-income-backup.json") }, onImport = { importBackup.launch(arrayOf("application/json", "text/json", "*/*")) })
                }
            }
        }
    }

    if (showAdd) {
        IncomeDialog(editing, categories, onDismiss = { showAdd = false }, onSave = { item ->
            val isNew = item.id == 0L
            scope.launch {
                runCatching {
                    if (isNew) dao.addIncome(item) else dao.updateIncome(item)
                }.onSuccess {
                    showAdd = false
                    snackbarMessage = if (isNew) "Поступление добавлено" else "Изменения сохранены"
                }.onFailure {
                    snackbarMessage = "Не удалось сохранить поступление: " + (it.message ?: "ошибка базы данных")
                }
            }
        })
    }
    if (showOrderDialog) {
        OrderDialog(existing = editingOrder, onDismiss = { showOrderDialog = false }, onSave = { order ->
            scope.launch {
                runCatching {
                    if (order.id == 0L) dao.addOrder(order) else dao.updateOrder(order)
                }.onSuccess {
                    showOrderDialog = false
                    snackbarMessage = if (order.id == 0L) "Заказ добавлен" else "Заказ обновлён"
                }.onFailure { snackbarMessage = "Не удалось сохранить заказ: " + (it.message ?: "ошибка базы данных") }
            }
        })
    }
    if (showCategory) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { showCategory = false }, containerColor = Card,
            title = { Text("Новая категория", color = MainText) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Название") }, singleLine = true, colors = rikaFieldColors()) },
            confirmButton = {
                TextButton(onClick = {
                    val cleanName = name.trim()
                    when {
                        cleanName.isEmpty() -> snackbarMessage = "Введи название категории"
                        cleanName.length > 40 -> snackbarMessage = "Название категории: максимум 40 символов"
                        categories.any { it.name.equals(cleanName, ignoreCase = true) } -> snackbarMessage = "Такая категория уже существует"
                        else -> {
                            scope.launch {
                                runCatching { dao.addCategory(CategoryEntity(name = cleanName)) }
                                    .onSuccess { snackbarMessage = "Категория добавлена" }
                                    .onFailure { snackbarMessage = "Не удалось добавить категорию" }
                            }
                            showCategory = false
                        }
                    }
                }) { Text("Добавить", color = Accent) }
            },
            dismissButton = { TextButton(onClick = { showCategory = false }) { Text("Отмена", color = Muted) } })
    }

    pendingImport?.let { backup ->
        AlertDialog(onDismissRequest = { pendingImport = null }, containerColor = Card,
            title = { Text("Восстановить резервную копию?", color = MainText) },
            text = { Text("Файл содержит " + backup.income.size + " поступлений, " + backup.orders.size + " заказов и " + backup.categories.size +
                " категорий. Текущие данные будут заменены. Это действие нельзя отменить.", color = Muted) },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    scope.launch {
                        runCatching {
                            dao.replaceAllData(backup.categories, backup.income, backup.orders)
                            preferences.edit().putLong("monthly_goal", backup.monthlyGoal).apply()
                            monthlyGoal = backup.monthlyGoal
                        }.onSuccess {
                            snackbarMessage = "Восстановлено: " + backup.income.size + " поступлений"
                        }.onFailure {
                            snackbarMessage = "Не удалось восстановить копию: " + (it.message ?: "ошибка базы данных")
                        }
                    }
                }) { Text("Заменить данные", color = Color(0xFFFF8888)) }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Отмена", color = Muted) } })
    }
}

private data class BackupData(
    val categories: List<CategoryEntity>,
    val income: List<IncomeEntity>,
    val orders: List<OrderEntity>,
    val monthlyGoal: Long
)

private fun parseBackup(raw: String): BackupData {
    val root = JSONObject(raw)
    require(root.optString("format") == "rika-income-backup") { "Это не резервная копия Rika Income" }
    val backupVersion = root.optInt("version", 0)
    require(backupVersion in 1..2) { "Версия резервной копии не поддерживается" }
    val categoryArray = root.getJSONArray("categories")
    require(categoryArray.length() in 1..100) { "В резервной копии должна быть хотя бы одна категория" }
    val restoredCategories = mutableListOf<CategoryEntity>()
    for (i in 0 until categoryArray.length()) {
        val category = categoryArray.getJSONObject(i)
        val id = category.getLong("id")
        val name = category.getString("name").trim()
        require(id > 0L) { "Некорректный ID категории" }
        require(name.isNotEmpty() && name.length <= 40) { "Некорректное название категории" }
        restoredCategories += CategoryEntity(id, name)
    }
    require(restoredCategories.map { it.id }.distinct().size == restoredCategories.size) { "В копии есть повторяющиеся категории" }
    require(restoredCategories.map { it.name.lowercase(Locale.ROOT) }.distinct().size == restoredCategories.size) { "В копии есть категории с одинаковыми названиями" }

    val validCategoryIds = restoredCategories.map { it.id }.toSet()
    val incomeArray = root.getJSONArray("income")
    require(incomeArray.length() <= 100000) { "Слишком много записей в резервной копии" }
    val restoredIncome = mutableListOf<IncomeEntity>()
    for (i in 0 until incomeArray.length()) {
        val item = incomeArray.getJSONObject(i)
        val id = item.getLong("id")
        val amount = item.getLong("amount")
        val receivedAt = item.getLong("receivedAt")
        val categoryValue = item.opt("categoryId")
        val categoryId = if (categoryValue == null || categoryValue == JSONObject.NULL) null
            else (categoryValue as? Number)?.toLong() ?: error("Некорректная категория у записи")
        val categoryName = item.getString("categoryName").trim()
        val note = item.optString("note")
        require(id > 0L) { "Некорректный ID поступления" }
        require(amount > 0L) { "В резервной копии найдена некорректная сумма" }
        require(receivedAt > 0L) { "В резервной копии найдена некорректная дата" }
        require(categoryId == null || categoryId in validCategoryIds) { "Запись ссылается на отсутствующую категорию" }
        require(categoryName.isNotEmpty() && categoryName.length <= 80) { "Некорректное название категории в записи" }
        require(note.length <= 2000) { "Слишком длинный комментарий в записи" }
        restoredIncome += IncomeEntity(id, amount, categoryId, categoryName, receivedAt, note)
    }
    require(restoredIncome.map { it.id }.distinct().size == restoredIncome.size) { "В копии есть повторяющиеся записи" }
    val restoredOrders = mutableListOf<OrderEntity>()
    val orderArray = root.optJSONArray("orders") ?: JSONArray()
    require(orderArray.length() <= 100000) { "Слишком много заказов в резервной копии" }
    val validStatuses = setOf("Новый", "В работе", "Готов", "Отправлен", "Оплачен", "Отменён")
    for (i in 0 until orderArray.length()) {
        val item = orderArray.getJSONObject(i)
        val id = item.getLong("id")
        val title = item.getString("title").trim()
        val customer = item.optString("customer").trim()
        val amount = item.getLong("amount")
        val deadlineValue = item.opt("deadline")
        val deadline = if (deadlineValue == null || deadlineValue == JSONObject.NULL) null
            else (deadlineValue as? Number)?.toLong() ?: error("Некорректный срок заказа")
        val status = item.getString("status")
        val note = item.optString("note")
        val createdAt = item.getLong("createdAt")
        val incomeValue = item.opt("incomeId")
        val incomeId = if (incomeValue == null || incomeValue == JSONObject.NULL) null
            else (incomeValue as? Number)?.toLong() ?: error("Некорректная связь дохода с заказом")
        require(id > 0L && title.isNotEmpty() && title.length <= 120) { "Некорректное название заказа" }
        require(customer.length <= 120 && amount > 0L && createdAt > 0L) { "Некорректные данные заказа" }
        require(status in validStatuses && note.length <= 2000) { "Некорректный статус или комментарий заказа" }
        require(incomeId == null || incomeId in restoredIncome.map { it.id }.toSet()) { "Заказ ссылается на отсутствующее поступление" }
        restoredOrders += OrderEntity(id, title, customer, amount, deadline, status, note, createdAt, incomeId)
    }
    require(restoredOrders.map { it.id }.distinct().size == restoredOrders.size) { "В копии есть повторяющиеся заказы" }
    val goal = root.optLong("monthlyGoal", 0L)
    require(goal >= 0L) { "Некорректная цель в резервной копии" }
    return BackupData(restoredCategories, restoredIncome, restoredOrders, goal)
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
    income: List<IncomeEntity>, categories: List<CategoryEntity>, month: YearMonth, monthlyGoal: Long,
    onMonth: (YearMonth) -> Unit, onAdd: () -> Unit, onEdit: (IncomeEntity) -> Unit,
    onHistory: () -> Unit, modifier: Modifier = Modifier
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
        if (monthlyGoal > 0) item {
            val progress = (total.toFloat() / monthlyGoal.toFloat()).coerceIn(0f, 1f)
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("ЦЕЛЬ МЕСЯЦА", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Text("${(progress * 100).toInt()}%", color = Accent, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(9.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).background(Border, RoundedCornerShape(8.dp))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(Accent, RoundedCornerShape(8.dp)))
                }
                Spacer(Modifier.height(7.dp))
                Text(if (total >= monthlyGoal) "Цель выполнена · ${money(total - monthlyGoal)} сверх плана" else "Осталось ${money(monthlyGoal - total)} до цели ${money(monthlyGoal)}", color = Muted, fontSize = 11.sp)
            }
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
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("ПОСЛЕДНИЕ ПОСТУПЛЕНИЯ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    TextButton(onClick = onHistory) { Text("Вся история →", color = Accent, fontSize = 11.sp) }
                }
                val recentItems = income.take(3)
                if (recentItems.isEmpty()) {
                    Text("Здесь появятся последние поступления.", color = Muted, fontSize = 12.sp)
                } else {
                    recentItems.forEachIndexed { index, item ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onEdit(item) }.padding(vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(item.categoryName, color = MainText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    Instant.ofEpochMilli(item.receivedAt).atZone(ZoneId.systemDefault())
                                        .format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) +
                                        if (item.note.isNotBlank()) " · " + item.note else "",
                                    color = Muted, fontSize = 10.sp, maxLines = 1
                                )
                            }
                            Text("+${money(item.amount)}", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (index != recentItems.lastIndex) Divider(color = Border)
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
    val amountFocusRequester = remember(existing) { FocusRequester() }
    LaunchedEffect(existing) {
        if (existing == null) amountFocusRequester.requestFocus()
    }
    val selectedName = categories.firstOrNull { it.id == categoryId }?.name ?: existing?.categoryName ?: "Другое"
    val parsedAmount = amount.toLongOrNull()
    val amountValid = parsedAmount != null && parsedAmount > 0L
    val saveIncome: () -> Unit = {
        if (amountValid) onSave(IncomeEntity(existing?.id ?: 0, parsedAmount!!, categoryId, selectedName, date, note.trim()))
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Card,
        title = { Text(if (existing == null) "Новый доход" else "Изменить доход", color = MainText) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter(Char::isDigit).take(18) },
                    modifier = Modifier.focusRequester(amountFocusRequester),
                    label = { Text("Сумма, ₽") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { saveIncome() }),
                    singleLine = true,
                    colors = rikaFieldColors()
                )
                if (!amountValid) {
                    Text(
                        if (amount.isBlank()) "Укажи сумму поступления."
                        else "Сумма должна быть больше нуля и помещаться в число.",
                        color = Color(0xFFFF8888), fontSize = 11.sp
                    )
                }
                Text("Категория", color = Muted, fontSize = 12.sp)
                var expanded by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { expanded = true }, colors = ButtonDefaults.outlinedButtonColors(contentColor = Accent)) { Text(selectedName, color = MainText); Icon(Icons.Default.ArrowDropDown, null, tint = Accent) }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        categories.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, onClick = { categoryId = c.id; expanded = false }) }
                    }
                }
                OutlinedButton(onClick = {
                    val d = Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()).toLocalDate()
                    DatePickerDialog(context, { _, y, m, day ->
                        date = LocalDate.of(y, m + 1, day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }, d.year, d.monthValue - 1, d.dayOfMonth).show()
                }) { Icon(Icons.Default.CalendarMonth, null, tint = Accent); Spacer(Modifier.width(8.dp)); Text(Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), color = Accent) }
                OutlinedTextField(value = note, onValueChange = { note = it.take(2000) }, label = { Text("Комментарий (необязательно)") }, colors = rikaFieldColors())
            }
        },
        confirmButton = {
            TextButton(onClick = saveIncome, enabled = amountValid) { Text("Сохранить", color = Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = Muted) } }
    )
}

@Composable
private fun HistoryScreen(income: List<IncomeEntity>, categories: List<CategoryEntity>, modifier: Modifier = Modifier, onEdit: (IncomeEntity) -> Unit, onDelete: (IncomeEntity) -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("Все") }
    var pendingDelete by remember { mutableStateOf<IncomeEntity?>(null) }
    val filters = listOf("Все") + (categories.map { it.name } + income.map { it.categoryName }).distinct().sorted()
    val filtered = income.filter {
        val dateText = Instant.ofEpochMilli(it.receivedAt).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        (query.isBlank() || it.categoryName.contains(query, true) || it.note.contains(query, true)
            || it.amount.toString().contains(query) || dateText.contains(query)) &&
            (filter == "Все" || it.categoryName == filter)
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(top = 22.dp, bottom = 90.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PageTitle("История", "ВСЕ ПОСТУПЛЕНИЯ") }
        item { OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Сумма, дата, категория или комментарий") }, leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) }, singleLine = true, colors = rikaFieldColors()) }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                filters.forEach { value ->
                    FilterChip(selected = filter == value, onClick = { filter = value },
                        label = { Text(value, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent, selectedLabelColor = Bg,
                            containerColor = Secondary, labelColor = Muted))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("НАЙДЕНО: ${filtered.size}", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text(money(filtered.sumOf { it.amount }), color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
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
                            IconButton(onClick = { pendingDelete = item }) { Icon(Icons.Default.DeleteOutline, null, tint = Muted) }
                        }
                    }
                }
            }
        }
        if (filtered.isEmpty()) item {
            Text(
                if (income.isEmpty()) "Поступлений пока нет. Нажми +, чтобы добавить первое."
                else if (query.isNotBlank() || filter != "Все") "Ничего не найдено. Измени запрос или фильтр."
                else "Записей пока нет.",
                color = Muted, fontSize = 12.sp
            )
        }
    }
    pendingDelete?.let { item ->
        AlertDialog(onDismissRequest = { pendingDelete = null }, containerColor = Card,
            title = { Text("Удалить поступление?", color = MainText) },
            text = { Text("Запись на ${money(item.amount)} будет удалена без возможности отмены.", color = Muted) },
            confirmButton = { TextButton(onClick = { onDelete(item); pendingDelete = null }) { Text("Удалить", color = Color(0xFFFF7777)) } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Отмена", color = Muted) } })
    }
}


@Composable
private fun StatsScreen(income: List<IncomeEntity>, modifier: Modifier = Modifier) {
    val zone = ZoneId.systemDefault()
    val total = income.sumOf { it.amount }
    val allMonths = income.groupBy { YearMonth.from(Instant.ofEpochMilli(it.receivedAt).atZone(zone)) }
        .mapValues { it.value.sumOf(IncomeEntity::amount) }
    val currentMonth = YearMonth.now(zone)
    val byMonth = (5 downTo 0).map { offset ->
        val month = currentMonth.minusMonths(offset.toLong())
        month to (allMonths[month] ?: 0L)
    }
    val bestMonth = allMonths.maxByOrNull { it.value }
    val dailyTotals = income.groupBy { Instant.ofEpochMilli(it.receivedAt).atZone(zone).toLocalDate() }
        .mapValues { it.value.sumOf(IncomeEntity::amount) }
    val bestDay = dailyTotals.maxByOrNull { it.value }
    val weeklyTotals = income.groupBy {
        val date = Instant.ofEpochMilli(it.receivedAt).atZone(zone).toLocalDate()
        date.with(WeekFields.of(Locale("ru")).dayOfWeek(), 1)
    }.mapValues { it.value.sumOf(IncomeEntity::amount) }
    val bestWeek = weeklyTotals.maxByOrNull { it.value }
    val categoryTotals = income.groupBy { it.categoryName }.mapValues { it.value.sumOf(IncomeEntity::amount) }
        .toList().sortedByDescending { it.second }
    var calendarMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember(calendarMonth) { mutableStateOf<LocalDate?>(null) }
    val selectedDayItems = selectedDate?.let { day ->
        income.filter { Instant.ofEpochMilli(it.receivedAt).atZone(zone).toLocalDate() == day }
            .sortedByDescending { it.receivedAt }
    } ?: emptyList()
    val firstDay = calendarMonth.atDay(1)
    val offset = firstDay.dayOfWeek.value - 1
    val days: List<LocalDate?> = List(offset) { null } +
        (1..calendarMonth.lengthOfMonth()).map { calendarMonth.atDay(it) }
    val fmt = DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru"))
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
                Text("КАЛЕНДАРЬ ПОСТУПЛЕНИЙ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { calendarMonth = calendarMonth.minusMonths(1) }) { Text("‹", color = Accent, fontSize = 20.sp) }
                    Text(calendarMonth.format(fmt).replaceFirstChar { it.uppercase() }, color = MainText, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { calendarMonth = calendarMonth.plusMonths(1) }) { Text("›", color = Accent, fontSize = 20.sp) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    listOf("ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС").forEach { Text(it, color = Muted, fontSize = 9.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                }
                days.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        week.forEach { date ->
                            Box(
                                Modifier.weight(1f).height(43.dp).padding(2.dp)
                                    .then(if (date == selectedDate) Modifier.background(Accent, RoundedCornerShape(4.dp))
                                        else if (date != null && dailyTotals.containsKey(date)) Modifier.background(Secondary, RoundedCornerShape(4.dp)) else Modifier)
                                    .clickable(enabled = date != null) { selectedDate = date },
                                contentAlignment = Alignment.Center
                            ) {
                                if (date != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(date.dayOfMonth.toString(),
                                        color = if (date == selectedDate) Bg else if (dailyTotals.containsKey(date)) Accent else MainText,
                                        fontSize = 12.sp,
                                        fontWeight = if (date == selectedDate || dailyTotals.containsKey(date)) FontWeight.Bold else FontWeight.Normal)
                                    if (dailyTotals.containsKey(date)) Box(Modifier.size(4.dp).background(if (date == selectedDate) Bg else Accent, RoundedCornerShape(50)))
                                }
                            }
                        }
                        repeat(7-week.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                val calendarSum = dailyTotals.filterKeys { YearMonth.from(it) == calendarMonth }.values.sum()
                Text("За месяц: ${money(calendarSum)} · ${dailyTotals.keys.count { YearMonth.from(it) == calendarMonth }} дней с доходом", color = Muted, fontSize = 11.sp)
                if (selectedDate != null) {
                    Spacer(Modifier.height(12.dp))
                    Divider(color = Border)
                    Spacer(Modifier.height(10.dp))
                    Text(selectedDate!!.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru"))).replaceFirstChar { it.uppercase() },
                        color = MainText, fontWeight = FontWeight.SemiBold)
                    Text("Итого за день: ${money(selectedDayItems.sumOf { it.amount })} · ${selectedDayItems.size} поступлений",
                        color = Accent, fontSize = 12.sp)
                    if (selectedDayItems.isEmpty()) {
                        Text("В этот день поступлений не было.", color = Muted, fontSize = 11.sp)
                    } else {
                        selectedDayItems.forEach { entry ->
                            Row(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.categoryName, color = MainText, fontSize = 12.sp)
                                    if (entry.note.isNotBlank()) Text(entry.note, color = Muted, fontSize = 10.sp)
                                }
                                Text("+${money(entry.amount)}", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                } else {
                    Text("Нажми на день, чтобы посмотреть поступления.", color = Muted, fontSize = 11.sp)
                }
            }
        }
        item {
            Panel {
                Text("СРАВНЕНИЕ МЕСЯЦЕВ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(14.dp))
                val max = (byMonth.maxOfOrNull { it.second } ?: 1L).coerceAtLeast(1L)
                byMonth.forEachIndexed { index, (month, amount) ->
                    val previous = byMonth.getOrNull(index - 1)?.second
                    val delta = if (previous != null && previous > 0) ((amount - previous).toDouble() / previous * 100).toInt() else null
                    Column(Modifier.padding(bottom = 12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(month.format(DateTimeFormatter.ofPattern("LLL yy", Locale("ru"))).replaceFirstChar { it.uppercase() }, color = MainText, fontSize = 12.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (delta != null) Text(" ${if (delta >= 0) "+" else ""}$delta%", color = if (delta >= 0) Accent else Color(0xFFFF8888), fontSize = 10.sp)
                                Spacer(Modifier.width(8.dp))
                                Text(money(amount), color = MainText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Box(Modifier.fillMaxWidth().height(5.dp).background(Border, RoundedCornerShape(5.dp))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth((amount.toFloat()/max).coerceIn(0f,1f)).background(Accent, RoundedCornerShape(5.dp)))
                        }
                    }
                }
                if (byMonth.isEmpty()) Text("Пока нет данных для сравнения.", color = Muted, fontSize = 12.sp)
            }
        }
        item {
            Panel {
                Text("РЕКОРДЫ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text("Самый прибыльный месяц", color = Muted, fontSize = 11.sp)
                Text(bestMonth?.let { "${it.key.format(fmt)} — ${money(it.value)}" } ?: "—", color = MainText, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text("Самый прибыльный день", color = Muted, fontSize = 11.sp)
                Text(bestDay?.let { "${it.key.format(DateTimeFormatter.ofPattern("dd MMMM yyyy", Locale("ru")))} — ${money(it.value)}" } ?: "—", color = MainText, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text("Самая прибыльная неделя", color = Muted, fontSize = 11.sp)
                Text(bestWeek?.let { "с ${it.key.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))} — ${money(it.value)}" } ?: "—", color = MainText, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text("Лучшая категория", color = Muted, fontSize = 11.sp)
                Text(categoryTotals.firstOrNull()?.let { "${it.first} — ${money(it.second)}" } ?: "—", color = MainText, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SettingsScreen(categories: List<CategoryEntity>, monthlyGoal: Long, modifier: Modifier = Modifier, onAdd: () -> Unit, onDelete: (CategoryEntity) -> Unit, onSaveGoal: (Long) -> Unit, onExport: () -> Unit, onImport: () -> Unit) {
    var goalText by remember(monthlyGoal) { mutableStateOf(if (monthlyGoal > 0) monthlyGoal.toString() else "") }
    var pendingCategoryDelete by remember { mutableStateOf<CategoryEntity?>(null) }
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
                        IconButton(onClick = { if (categories.size > 1) pendingCategoryDelete = c }) { Icon(Icons.Default.DeleteOutline, null, tint = Muted) }
                    }
                }
            }
        }
        item {
            Panel {
                Text("ЦЕЛЬ ЗАРАБОТКА", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text("План на каждый месяц", color = MainText, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = goalText, onValueChange = { goalText = it.filter(Char::isDigit) }, label = { Text("Сумма цели, ₽") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth(), colors = rikaFieldColors())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { onSaveGoal(goalText.toLongOrNull()?.coerceAtLeast(0L) ?: 0L) }) { Text("Сохранить цель", color = Accent) }
                }
            }
        }
        item {
            Panel {
                Text("РЕЗЕРВНАЯ КОПИЯ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text("Сохрани или восстанови все поступления и категории.", color = MainText, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onExport) { Icon(Icons.Default.Upload, null, tint = Accent); Text("Экспорт", color = Accent) }
                    TextButton(onClick = onImport) { Icon(Icons.Default.Download, null, tint = Accent); Text("Импорт", color = Accent) }
                }
                Text("Импорт заменит текущие записи данными из файла.", color = Muted, fontSize = 10.sp)
            }
        }
        item {
            Panel {
                Text("О ПРИЛОЖЕНИИ", color = Muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text("Rika Income", color = MainText, fontWeight = FontWeight.Bold)
                Text("Версия 1.4.0 · Локальное хранение · Без аккаунта и облака", color = Muted, fontSize = 11.sp)
            }
        }
    }
    pendingCategoryDelete?.let { category ->
        AlertDialog(onDismissRequest = { pendingCategoryDelete = null }, containerColor = Card,
            title = { Text("Удалить категорию?", color = MainText) },
            text = { Text("Существующие поступления сохранят название «${category.name}», но категория исчезнет из списка.", color = Muted) },
            confirmButton = { TextButton(onClick = { onDelete(category); pendingCategoryDelete = null }) { Text("Удалить", color = Color(0xFFFF7777)) } },
            dismissButton = { TextButton(onClick = { pendingCategoryDelete = null }) { Text("Отмена", color = Muted) } })
    }
}


@Composable
private fun rikaFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = MainText,
    unfocusedTextColor = MainText,
    focusedBorderColor = Accent,
    unfocusedBorderColor = Border,
    focusedLabelColor = Accent,
    unfocusedLabelColor = Muted,
    cursorColor = Accent,
    focusedContainerColor = Secondary,
    unfocusedContainerColor = Secondary
)

private fun money(value: Long): String = "%,d ₽".format(Locale("ru", "RU"), value).replace(',', ' ')
private fun compact(value: Long): String = if (value >= 1000) "${value / 1000}к" else value.toString()


private val orderStatuses = listOf("Новый", "В работе", "Готов", "Отправлен", "Оплачен", "Отменён")

@Composable
private fun OrdersScreen(
    orders: List<OrderEntity>,
    onAdd: () -> Unit,
    onEdit: (OrderEntity) -> Unit,
    onStatus: (OrderEntity, String) -> Unit,
    onDelete: (OrderEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var filter by remember { mutableStateOf("Все") }
    var pendingDelete by remember { mutableStateOf<OrderEntity?>(null) }
    val filters = listOf("Все") + orderStatuses
    val visible = orders.filter { filter == "Все" || it.status == filter }
    val active = orders.filter { it.status !in listOf("Оплачен", "Отменён") }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = PaddingValues(top = 22.dp, bottom = 90.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { PageTitle("Заказы", "РАБОТЫ И ОЖИДАЕМАЯ ОПЛАТА") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Panel(Modifier.weight(1f)) {
                    Text("АКТИВНЫЕ", color = Muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    Text(active.size.toString(), color = Accent, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                }
                Panel(Modifier.weight(1f)) {
                    Text("ОЖИДАЕТСЯ", color = Muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    Text(money(active.sumOf { it.amount }), color = MainText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                filters.forEach { value ->
                    FilterChip(selected = filter == value, onClick = { filter = value },
                        label = { Text(value, fontSize = 11.sp) })
                }
            }
        }
        item {
            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg)) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Новый заказ")
            }
        }
        if (visible.isEmpty()) item {
            Text(if (orders.isEmpty()) "Заказов пока нет. Добавь первый, чтобы отслеживать работу и оплату."
                else "Заказов с таким статусом нет.", color = Muted, fontSize = 12.sp)
        }
        items(visible, key = { it.id }) { order ->
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(order.title, color = MainText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        if (order.customer.isNotBlank()) Text(order.customer, color = Muted, fontSize = 11.sp)
                    }
                    Text(money(order.amount), color = Accent, fontWeight = FontWeight.Bold)
                }
                if (order.deadline != null) {
                    Text("Срок: " + Instant.ofEpochMilli(order.deadline).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), color = Muted, fontSize = 11.sp)
                }
                if (order.note.isNotBlank()) Text(order.note, color = Muted, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    var expanded by remember(order.id) { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { expanded = true }, enabled = order.status != "Оплачен") {
                            Text(order.status + if (order.status == "Оплачен") "" else " ▾",
                                color = when (order.status) {
                                    "Оплачен" -> Accent
                                    "Отменён" -> Color(0xFFFF8888)
                                    else -> MainText
                                })
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            orderStatuses.filter { it != order.status }.forEach { status ->
                                DropdownMenuItem(text = { Text(status) }, onClick = {
                                    expanded = false
                                    onStatus(order, status)
                                })
                            }
                        }
                    }
                    Row {
                        if (order.status != "Оплачен") {
                            IconButton(onClick = { onEdit(order) }) { Icon(Icons.Default.Edit, null, tint = Muted) }
                        }
                        IconButton(onClick = { pendingDelete = order }) { Icon(Icons.Default.DeleteOutline, null, tint = Muted) }
                    }
                }
            }
        }
    }
    pendingDelete?.let { order ->
        AlertDialog(onDismissRequest = { pendingDelete = null }, containerColor = Card,
            title = { Text("Удалить заказ?", color = MainText) },
            text = { Text("Заказ «${order.title}» будет удалён. Уже записанное поступление останется в доходах.", color = Muted) },
            confirmButton = { TextButton(onClick = { onDelete(order); pendingDelete = null }) { Text("Удалить", color = Color(0xFFFF7777)) } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Отмена", color = Muted) } })
    }
}

@Composable
private fun OrderDialog(existing: OrderEntity?, onDismiss: () -> Unit, onSave: (OrderEntity) -> Unit) {
    var title by remember(existing) { mutableStateOf(existing?.title ?: "") }
    var customer by remember(existing) { mutableStateOf(existing?.customer ?: "") }
    var amount by remember(existing) { mutableStateOf(existing?.amount?.toString() ?: "") }
    var deadline by remember(existing) { mutableStateOf(existing?.deadline) }
    var note by remember(existing) { mutableStateOf(existing?.note ?: "") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val parsed = amount.toLongOrNull()
    val valid = title.trim().isNotEmpty() && title.length <= 120 && parsed != null && parsed > 0L
    AlertDialog(onDismissRequest = onDismiss, containerColor = Card,
        title = { Text(if (existing == null) "Новый заказ" else "Изменить заказ", color = MainText) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(title, { title = it.take(120) }, label = { Text("Что нужно сделать") },
                    singleLine = true, colors = rikaFieldColors())
                OutlinedTextField(customer, { customer = it.take(120) }, label = { Text("Заказчик (необязательно)") },
                    singleLine = true, colors = rikaFieldColors())
                OutlinedTextField(amount, { amount = it.filter(Char::isDigit).take(18) },
                    label = { Text("Стоимость, ₽") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = rikaFieldColors())
                OutlinedButton(onClick = {
                    val current = deadline?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() } ?: LocalDate.now()
                    DatePickerDialog(context, { _, y, m, d ->
                        deadline = LocalDate.of(y, m + 1, d).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }, current.year, current.monthValue - 1, current.dayOfMonth).show()
                }) {
                    Icon(Icons.Default.CalendarMonth, null, tint = Accent); Spacer(Modifier.width(7.dp))
                    Text(deadline?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) } ?: "Указать срок", color = Accent)
                }
                OutlinedTextField(note, { note = it.take(2000) }, label = { Text("Комментарий (необязательно)") },
                    colors = rikaFieldColors())
                if (!valid) Text("Укажи название работы и сумму больше нуля.", color = Color(0xFFFF8888), fontSize = 11.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(OrderEntity(
                    id = existing?.id ?: 0L, title = title.trim(), customer = customer.trim(),
                    amount = parsed!!, deadline = deadline, status = existing?.status ?: "Новый",
                    note = note.trim(), createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                    incomeId = existing?.incomeId
                ))
            }) { Text("Сохранить", color = Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = Muted) } }
    )
}
