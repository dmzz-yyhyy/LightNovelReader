package indi.dmzz_yyhyy.lightnovelreader.data.work

enum class BookDownloadState(val finished: Boolean = false) {
    QUEUED, RUNNING, SUCCEEDED(true), FAILED(true), CANCELLED(true)
}