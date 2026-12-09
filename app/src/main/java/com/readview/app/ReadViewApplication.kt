package com.readview.app

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class ReadViewApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
    }
}
