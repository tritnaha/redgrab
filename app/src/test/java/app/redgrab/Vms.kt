package app.redgrab

import android.app.Application
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel

/**
 * The tests' view models. On the phone there is one; here each test makes its own, and one that was left behind goes on listening:
 * it took "a backup has ended" ([BackupJob.finished]) from the test that waited for it, when all classes run in one process.
 */
internal object Vms {
    private val all = ArrayList<MainViewModel>()
    /** A new one for this test's [app]. Those of the tests before are ended. */
    @Synchronized fun of(app: RedGrabApp): MainViewModel {
        all.removeAll { vm -> (vm.getApplication<Application>() !== app).also { if (it) vm.viewModelScope.cancel() } }
        return MainViewModel(app).also { all += it }
    }
}
