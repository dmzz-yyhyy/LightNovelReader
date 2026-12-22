package indi.dmzz_yyhyy.lightnovelreader.data.image

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ImagePostProcessingViewModel @Inject constructor(
    val imagePostProcessingManager: ImagePostProcessingManager
) : ViewModel()