package net.broodjeaap.onetrack

import android.app.Application
import net.broodjeaap.onetrack.carrier.Carriers
import net.broodjeaap.onetrack.data.AccountRepository
import net.broodjeaap.onetrack.data.ParcelRepository
import net.broodjeaap.onetrack.refresh.createNotificationChannel
import net.broodjeaap.onetrack.refresh.scheduleDailySync
import net.broodjeaap.onetrack.refresh.schedulePeriodicRefresh
import net.broodjeaap.onetrack.web.WebCapture

class OneTrackApp : Application() {
    lateinit var repository: ParcelRepository
    lateinit var accounts: AccountRepository
    lateinit var carriers: Carriers

    override fun onCreate() {
        super.onCreate()
        repository = ParcelRepository(this)
        accounts = AccountRepository(this)
        carriers = Carriers(WebCapture(this))
        createNotificationChannel(this)
        schedulePeriodicRefresh(this)
        scheduleDailySync(this)
    }
}
