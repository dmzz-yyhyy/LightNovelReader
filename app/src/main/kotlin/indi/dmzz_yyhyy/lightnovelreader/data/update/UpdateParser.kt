package indi.dmzz_yyhyy.lightnovelreader.data.update

import com.github.michaelbull.result.Result
import kotlinx.coroutines.flow.MutableStateFlow

interface UpdateParser {
    fun parser(updatePhase: MutableStateFlow<String>): Result<Release, Throwable>
}
