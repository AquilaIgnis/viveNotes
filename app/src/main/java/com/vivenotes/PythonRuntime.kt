package com.vivenotes

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

/** Math and spelling can be the first user of the process-wide interpreter. */
internal fun pythonRuntime(context: Context): Python {
    if (!Python.isStarted()) synchronized(Python::class.java) {
        if (!Python.isStarted()) Python.start(AndroidPlatform(context.applicationContext))
    }
    return Python.getInstance()
}
