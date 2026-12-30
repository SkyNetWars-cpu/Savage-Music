package com.example

import android.app.Application
import com.example.data.local.PreferencesStore
import com.example.data.local.SavageDatabase
import com.example.data.local.SavageRepository
import com.example.data.scanner.AudioLibraryScanner
import com.example.dsp.SavageDspProcessor

class SavageMusicApp : Application() {
    lateinit var dspProcessor: SavageDspProcessor
        private set
    lateinit var preferencesStore: PreferencesStore
        private set
    lateinit var repository: SavageRepository
        private set
    lateinit var libraryScanner: AudioLibraryScanner
        private set

    override fun onCreate() {
        super.onCreate()
        dspProcessor = SavageDspProcessor()
        preferencesStore = PreferencesStore(this)
        repository = SavageRepository(SavageDatabase.getInstance(this))
        libraryScanner = AudioLibraryScanner(this, repository)
    }
}
