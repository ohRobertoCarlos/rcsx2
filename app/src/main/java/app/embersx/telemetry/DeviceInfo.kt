package app.embersx.telemetry

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.GLES20
import android.os.Build
import android.system.Os
import android.system.OsConstants
import app.embersx.AppInfo
import app.embersx.core.Ps2Core
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Dados do aparelho que ajudam a achar problemas por hardware. Nada que identifique a pessoa. */
object DeviceInfo {
    fun collect(context: Context): JSONObject {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val dm = context.resources.displayMetrics
        return JSONObject().apply {
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("device", Build.DEVICE)
            put("hardware", Build.HARDWARE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                put("soc_manufacturer", Build.SOC_MANUFACTURER)
                put("soc_model", Build.SOC_MODEL)
            }
            put("android_sdk", Build.VERSION.SDK_INT)
            put("android_release", Build.VERSION.RELEASE)
            put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "")
            put("ram_mb", mem.totalMem / (1024 * 1024))
            put("cpu_cores", Runtime.getRuntime().availableProcessors())
            put("cpu_max_mhz", JSONArray(cpuMaxMhz()))
            put("page_size", runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(0L))
            put("gpu", gpu(context))
            put("screen", "${maxOf(dm.widthPixels, dm.heightPixels)}x${minOf(dm.widthPixels, dm.heightPixels)}")
            put("app_version", AppInfo.version)
            put("core_version", if (Ps2Core.available) Ps2Core.version() else "")
        }
    }

    /** Frequência máxima de cada núcleo (MHz): mostra os clusters big.LITTLE. */
    private fun cpuMaxMhz(): List<Int> = (0 until Runtime.getRuntime().availableProcessors()).map { i ->
        runCatching {
            File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toInt() / 1000
        }.getOrDefault(0)
    }

    /** Nome da GPU (GL_RENDERER), lido uma vez por um contexto EGL descartável e guardado. */
    private fun gpu(context: Context): String {
        val sp = context.getSharedPreferences("privacy", Context.MODE_PRIVATE)
        sp.getString("gpu_name", null)?.let { return it }
        val name = runCatching { queryGpu() }.getOrNull().orEmpty()
        if (name.isNotEmpty()) sp.edit().putString("gpu_name", name).apply()
        return name
    }

    private fun queryGpu(): String {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return ""
        try {
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val count = IntArray(1)
            val attribs = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
            if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) || count[0] == 0) return ""
            val ctx = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            val surf = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            try {
                EGL14.eglMakeCurrent(display, surf, surf, ctx)
                return GLES20.glGetString(GLES20.GL_RENDERER).orEmpty()
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surf)
                EGL14.eglDestroyContext(display, ctx)
            }
        } finally {
            EGL14.eglTerminate(display)
        }
    }
}
