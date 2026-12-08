package com.sherkoo.smartgallery

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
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
    private lateinit var adapter: PhotoAdapter
    private lateinit var db: PhotoCacheDb

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var indexingJob: Job? = null
    private val labelerDelegate = lazy {
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder()
                .setConfidenceThreshold(0.20f)
                .build()
        )
    }
    private val labeler by labelerDelegate

    private val imagePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) findSimilar(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = PhotoCacheDb(this)
        buildUi()
        adapter = PhotoAdapter { openPhoto(it) }
        resultsView.adapter = adapter
        resultsView.layoutManager = GridLayoutManager(this, 2)

        if (hasImagePermission()) {
            startIndexing()
        } else {
            status.text = "برای ساخت فهرست عکس‌ها، اجازه دسترسی به تصاویر را بده."
        }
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
            text = "جست‌وجوی سریع در فهرست هوشمند عکس‌ها"
            textSize = 14f
            setTextColor(0xFFB9C7C9.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, dp(18))
        }
        queryBox = TextInputEditText(this).apply {
            hint = "مثلاً چوب، ماشین، درخت، گربه..."
