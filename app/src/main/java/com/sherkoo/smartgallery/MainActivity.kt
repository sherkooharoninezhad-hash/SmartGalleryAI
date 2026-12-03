package com.sherkoo.smartgallery

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import java.util.Locale
import kotlin.math.max

class MainActivity : AppCompatActivity() {
    private lateinit var queryBox: TextInputEditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var resultsView: RecyclerView
    private lateinit var modeButton: MaterialButton
    private lateinit var adapter: PhotoAdapter
    private lateinit var cacheDb: PhotoCacheDb
    private var referenceUri: Uri? = null
    private var onlineMode = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val labelerDelegate = lazy {
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder().setConfidenceThreshold(0.25f).build()
        )
    }
    private val labeler by labelerDelegate

    private val imagePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                referenceUri = uri
                status.text = "عکس نمونه انتخاب شد؛ حالا «پیدا کردن مشابه‌ها» را بزن."
                findSimilar(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cacheDb = PhotoCacheDb(this)
        buildUi()
        adapter = PhotoAdapter { uri -> openPhoto(uri) }
        resultsView.adapter = adapter
        resultsView.layoutManager = GridLayoutManager(this, 2)
        if (hasImagePermission()) status.text = "آماده جست‌وجو در گالری هستم."
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(12))
            setBackgroundColor(0xFF101820.toInt())
        }
        val title = TextView(this).apply {
            text = "Smart Gallery AI"
            textSize = 25f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "جست‌وجوی هوشمند بین عکس‌های گوشی"
            textSize = 14f
            setTextColor(0xFFB9C7C9.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, dp(18))
        }
        queryBox = TextInputEditText(this).apply {
            hint = "مثلاً چوب، ماشین، درخت، گربه..."
            textSize = 16f
            setTextColor(0xFF17212B.toInt())
            setHintTextColor(0xFF66717B.toInt())
            setSingleLine(true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(Color.WHITE)
        }
        val textSearch = button("جست‌وجو در تمام عکس‌ها") { searchText() }
        val similar = button("انتخاب عکس نمونه و یافتن مشابه‌ها") {
            imagePicker.launch(arrayOf("image/*"))
        }
        modeButton = button("حالت: آفلاین روی گوشی  |  تغییر حالت") {
            onlineMode = !onlineMode
            if (onlineMode) {
                status.text = "حالت آنلاین انتخاب شد؛ سرویس ابری هنوز نیاز به تنظیم API دارد."
                modeText(true)
            } else {
                status.text = "حالت آفلاین فعال است؛ تحلیل تصاویر روی گوشی انجام می‌شود."
                modeText(false)
            }
        }
        status = TextView(this).apply {
            text = "برای شروع، اجازه دسترسی به عکس‌ها را بده."
            textSize = 13f
            setTextColor(0xFFE4ECEB.toInt())
            setPadding(0, dp(12), 0, dp(6))
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            visibility = View.GONE
            max = 100
        }
        resultsView = RecyclerView(this).apply {
            setBackgroundColor(0xFF101820.toInt())
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        root.addView(title)
        root.addView(subtitle)
        root.addView(queryBox, LinearLayout.LayoutParams(-1, dp(54)))
        root.addView(textSearch, marginParams())
        root.addView(similar, marginParams())
        root.addView(modeButton, marginParams())
        root.addView(status)
        root.addView(progress)
        root.addView(resultsView)
        setContentView(root)
    }

    private fun modeText(mode: Boolean) {
        modeButton.text = if (mode) "حالت: آنلاین (نیازمند API) | تغییر حالت"
        else "حالت: آفلاین روی گوشی | تغییر حالت"
    }

    private fun button(label: String, action: () -> Unit): MaterialButton =
        MaterialButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setOnClickListener { action() }
        }

    private fun marginParams() = LinearLayout.LayoutParams(-1, dp(48)).apply {
        topMargin = dp(8)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun hasImagePermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 34) {
            return ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
        }
        val permission = if (Build.VERSION.SDK_INT >= 33)
            Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestImagePermission(onGranted: () -> Unit) {
        if (hasImagePermission()) {
            onGranted()
            return
        }
        val permissions = if (Build.VERSION.SDK_INT >= 34)
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
        else if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

        ActivityCompat.requestPermissions(this, permissions, 42)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 42 && grantResults.any { it == PackageManager.PERMISSION_GRANTED })
            status.text = "دسترسی داده شد؛ دوباره جست‌وجو را بزن."
        else if (requestCode == 42)
            status.text = "برای جست‌وجوی عکس‌ها باید اجازه دسترسی بدهی."
    }

    private fun searchText() {
        val query = queryBox.text?.toString()?.trim().orEmpty()
        if (query.isBlank()) {
            status.text = "اول کلمه موردنظر را بنویس."
            return
        }
        requestImagePermission {
            runScan("در حال جست‌وجو برای «$query»...", needsHash = false) { _, labels, _ ->
                val terms = expandQuery(query)
                val score = labels.maxOfOrNull { label ->
                    val name = label.text.lowercase(Locale.ROOT)
                    if (terms.any { name.contains(it) || it.contains(name) })
                        label.confidence else 0f
                } ?: 0f
                if (score >= 0.22f) score else 0f
            }
        }
    }

    private fun findSimilar(sampleUri: Uri) {
        requestImagePermission {
            scope.launch {
                try {
                    status.text = "در حال آماده‌سازی عکس نمونه..."
                    val sample = withContext(Dispatchers.IO) { decodeSmallBitmap(sampleUri) }
                    if (sample == null) {
                        status.text = "خواندن عکس نمونه ممکن نشد."
                        return@launch
                    }
                    val sampleLabels = labeler.process(
                        InputImage.fromFilePath(this@MainActivity, sampleUri)
                    ).await()
                    val sampleNames = sampleLabels.associate {
                        it.text.lowercase(Locale.ROOT) to it.confidence
                    }
                    val sampleHash = averageHash(sample)
                    sample.recycle()

                    runScan("در حال یافتن تصاویر مشابه...", needsHash = true) { _, labels, hash ->
                        val names = labels.associate {
                            it.text.lowercase(Locale.ROOT) to it.confidence
                        }
                        val common = sampleNames.keys.intersect(names.keys)
                        val labelScore = if (sampleNames.isEmpty() || names.isEmpty()) 0f
                        else common.size.toFloat() / max(sampleNames.size, names.size)
                        val hashScore = if (hash == null) 0f else
                            1f - (java.lang.Long.bitCount(sampleHash xor hash) / 64f)
                        (labelScore * 0.72f + hashScore * 0.28f).coerceIn(0f, 1f)
                    }
                } catch (e: Exception) {
                    status.text = "خطا در تحلیل عکس نمونه: ${e.localizedMessage ?: "نامشخص"}"
                }
            }
        }
    }

    private fun runScan(
        message: String,
        needsHash: Boolean,
        scorer: (PhotoItem, List<LabelInfo>, Long?) -> Float
    ) {
        scope.launch {
            progress.visibility = View.VISIBLE
            progress.progress = 0
            status.text = message
            val found = mutableListOf<PhotoResult>()
            try {
                val items = withContext(Dispatchers.IO) { queryImages() }
                if (items.isEmpty()) {
                    status.text = "عکسی پیدا نشد یا دسترسی کامل داده نشده است."
                    return@launch
                }

                items.forEachIndexed { index, item ->
                    try {
                        var cached = withContext(Dispatchers.IO) { cacheDb.get(item) }

                        // مدل ML Kit فقط برای عکس‌های جدید/تغییرکرده اجرا می‌شود.
                        if (cached == null || (needsHash && cached.hash == null)) {
                            val labels = if (cached == null) {
                                labeler.process(
                                    InputImage.fromFilePath(this@MainActivity, item.uri)
                                ).await().map { LabelInfo(it.text, it.confidence) }
                            } else cached.labels

                            val hash = if (needsHash && cached?.hash == null) {
                                withContext(Dispatchers.IO) {
                                    decodeSmallBitmap(item.uri)?.let { bitmap ->
                                        val value = averageHash(bitmap)
                                        bitmap.recycle()
                                        value
                                    }
                                }
                            } else cached?.hash

                            cached = CachedPhoto(labels, hash)
                            withContext(Dispatchers.IO) { cacheDb.put(item, cached!!) }
                        }

                        val ready = cached ?: throw IllegalStateException("Cache entry missing")
                        val score = scorer(item, ready.labels, ready.hash)
                        if (score > 0f) found.add(PhotoResult(item.uri, score))
                    } catch (_: Exception) {
                        // فایل حذف‌شده یا غیرقابل‌خواندن از نتایج رد می‌شود.
                    }

                    progress.progress = ((index + 1) * 100 / items.size)
                    if ((index + 1) % 25 == 0 || index + 1 == items.size) {
                        status.text = "بررسی ${index + 1} از ${items.size} عکس..."
                        yield()
                    }
                }
                adapter.submit(found.sortedByDescending { it.score })
                status.text = "تمام شد: ${found.size} نتیجه از ${items.size} عکس. اطلاعات عکس‌ها ذخیره شد."
            } catch (e: Exception) {
                status.text = "جست‌وجو با خطا روبه‌رو شد: ${e.localizedMessage ?: "نامشخص"}"
            } finally {
                progress.visibility = View.GONE
            }
        }
    }

    private fun queryImages(): List<PhotoItem> {
        val output = mutableListOf<PhotoItem>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.SIZE
        )
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        val cursor: Cursor? = contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, null, null, sort
        )
        cursor?.use { c ->
            val idColumn = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val modifiedColumn = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
            val sizeColumn = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            while (c.moveToNext()) {
                val id = c.getLong(idColumn)
                val uri = Uri.withAppendedPath(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString()
                )
                output.add(
                    PhotoItem(uri, id, c.getLong(modifiedColumn), c.getLong(sizeColumn))
                )
            }
        }
        return output
    }

    private fun expandQuery(query: String): Set<String> {
        val normalized = query.lowercase(Locale.ROOT)
        val map = mapOf(
            "چوب" to setOf("wood", "wooden", "lumber", "timber", "plank", "tree", "forest", "furniture"),
            "درخت" to setOf("tree", "plant", "forest", "wood"),
            "ماشین" to setOf("car", "vehicle", "automobile", "truck"),
            "گربه" to setOf("cat", "kitten", "animal"),
            "سگ" to setOf("dog", "puppy", "animal"),
            "کوه" to setOf("mountain", "hill", "landscape"),
            "دریا" to setOf("sea", "ocean", "water", "beach"),
            "گل" to setOf("flower", "plant", "blossom"),
            "غذا" to setOf("food", "meal", "dish")
        )
        return map[normalized] ?: setOf(normalized, normalized.replace(" ", ""))
    }

    // Decode at thumbnail resolution, not the full multi-megapixel original.
    private fun decodeSmallBitmap(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: return null

        var sampleSize = 1
        val largest = max(bounds.outWidth, bounds.outHeight)
        while (largest / sampleSize > 256) sampleSize *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    private fun averageHash(bitmap: Bitmap): Long {
        val small = Bitmap.createScaledBitmap(bitmap, 8, 8, true)
        val pixels = IntArray(64)
        small.getPixels(pixels, 0, 8, 0, 0, 8, 8)
        val gray = IntArray(64)
        var total = 0L
        for (i in pixels.indices) {
            val p = pixels[i]
            val value = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
            gray[i] = value
            total += value
        }
        val average = total / 64
        var hash = 0L
        for (i in gray.indices) {
            if (gray[i] >= average) hash = hash or (1L shl i)
        }
        if (small !== bitmap) small.recycle()
        return hash
    }

    private fun openPhoto(uri: Uri) {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (_: Exception) {
            Toast.makeText(this, "باز کردن عکس ممکن نشد", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        if (labelerDelegate.isInitialized()) labeler.close()
        if (::cacheDb.isInitialized) cacheDb.close()
    }

    private fun <T> Lazy<T>.isInitializedCompat(): Boolean = isInitialized()
}

data class PhotoItem(val uri: Uri, val id: Long, val modified: Long, val size: Long)
data class LabelInfo(val text: String, val confidence: Float)
data class CachedPhoto(val labels: List<LabelInfo>, val hash: Long?)
data class PhotoResult(val uri: Uri, val score: Float)

class PhotoCacheDb(context: android.content.Context) :
    SQLiteOpenHelper(context, "smart_gallery_cache.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE photo_cache (
                id INTEGER PRIMARY KEY,
                modified INTEGER NOT NULL,
                size INTEGER NOT NULL,
                labels TEXT NOT NULL,
                hash TEXT
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun get(item: PhotoItem): CachedPhoto? {
        readableDatabase.query(
            "photo_cache", arrayOf("modified", "size", "labels", "hash"),
            "id=?", arrayOf(item.id.toString()), null, null, null
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            if (cursor.getLong(0) != item.modified || cursor.getLong(1) != item.size) {
                writableDatabase.delete("photo_cache", "id=?", arrayOf(item.id.toString()))
                return null
            }
            val labelsJson = JSONArray(cursor.getString(2))
            val labels = buildList {
                for (i in 0 until labelsJson.length()) {
                    val obj = labelsJson.getJSONObject(i)
                    add(LabelInfo(obj.getString("t"), obj.getDouble("c").toFloat()))
                }
            }
            val hash = if (cursor.isNull(3)) null else cursor.getString(3).toLongOrNull()
            return CachedPhoto(labels, hash)
        }
    }

    fun put(item: PhotoItem, cached: CachedPhoto) {
        val labelsJson = JSONArray()
        cached.labels.forEach { label ->
            labelsJson.put(
                org.json.JSONObject()
                    .put("t", label.text)
                    .put("c", label.confidence.toDouble())
            )
        }
        val values = ContentValues().apply {
            put("id", item.id)
            put("modified", item.modified)
            put("size", item.size)
            put("labels", labelsJson.toString())
            if (cached.hash == null) putNull("hash") else put("hash", cached.hash.toString())
        }
        writableDatabase.insertWithOnConflict(
            "photo_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
    }
}

class PhotoAdapter(private val onClick: (Uri) -> Unit) :
    RecyclerView.Adapter<PhotoAdapter.Holder>() {
    private val items = mutableListOf<PhotoResult>()

    fun submit(data: List<PhotoResult>) {
        items.clear()
        items.addAll(data)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val box = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(6, 6, 6, 12)
        }
        val image = ImageView(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 150)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val label = TextView(parent.context).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 5, 0, 0)
        }
        box.addView(image)
        box.addView(label)
        return Holder(box, image, label)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.image.setImageURI(item.uri)
        holder.label.text = "شباهت: ${(item.score * 100).toInt()}٪"
        holder.itemView.setOnClickListener { onClick(item.uri) }
    }

    class Holder(v: View, val image: ImageView, val label: TextView) :
        RecyclerView.ViewHolder(v)
}
