package app.framed.camera

import android.app.Application
import androidx.room.Room
import app.framed.camera.data.AppPreferences
import app.framed.camera.data.FramedDatabase
import app.framed.camera.data.PhotoRepository

class FramedApplication : Application() {

    lateinit var database: FramedDatabase
        private set

    lateinit var photoRepository: PhotoRepository
        private set

    lateinit var preferences: AppPreferences
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        database = Room.databaseBuilder(
            applicationContext,
            FramedDatabase::class.java,
            "framed_library.db",
        ).build()
        photoRepository = PhotoRepository(applicationContext, database.photoProjectDao())
    }
}
