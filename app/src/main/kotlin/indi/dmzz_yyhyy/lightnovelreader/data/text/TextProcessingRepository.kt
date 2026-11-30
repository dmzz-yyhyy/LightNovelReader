package indi.dmzz_yyhyy.lightnovelreader.data.text

import indi.dmzz_yyhyy.lightnovelreader.data.content.ContentComponentRepository
import indi.dmzz_yyhyy.lightnovelreader.data.format.FormatRepository
import indi.dmzz_yyhyy.lightnovelreader.utils.ofId
import io.nightfish.lightnovelreader.api.book.BookInformation
import io.nightfish.lightnovelreader.api.book.BookVolumes
import io.nightfish.lightnovelreader.api.book.ChapterContent
import io.nightfish.lightnovelreader.api.explore.ExploreDisplayBook
import io.nightfish.lightnovelreader.api.identifier.Identifier
import io.nightfish.lightnovelreader.api.plugin.PluginScope
import io.nightfish.lightnovelreader.api.text.TextProcessingRepositoryApi
import io.nightfish.lightnovelreader.api.text.TextProcessor
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TextProcessingRepository @Inject constructor(
    simplifiedTraditionalProcessor: SimplifiedTraditionalProcessor,
    formatRepository: FormatRepository,
    val contentComponentRepository: ContentComponentRepository
) : TextProcessingRepositoryApi {
    private data class Registration(val owner: PluginScope?, val processor: TextProcessor)

    private val lock = Any()
    private val processors = linkedMapOf<Identifier.TextProcessor, Registration>()

    override fun registerProcessors(
        identifier: Identifier.TextProcessor,
        processor: TextProcessor
    ) {
        register(identifier, processor, null)
    }

    fun scoped(scope: PluginScope): TextProcessingRepositoryApi =
        object : TextProcessingRepositoryApi {
            override fun registerProcessors(
                identifier: Identifier.TextProcessor,
                processor: TextProcessor
            ) {
                scope.register(this@TextProcessingRepository, { removeScope(scope) }) {
                    register(identifier, processor, scope)
                }
            }
        }

    private fun register(
        identifier: Identifier.TextProcessor,
        processor: TextProcessor,
        owner: PluginScope?
    ) {
        synchronized(lock) {
            if (identifier !in processors) processors[identifier] = Registration(owner, processor)
        }
    }

    private fun removeScope(scope: PluginScope) {
        synchronized(lock) { processors.values.removeAll { it.owner === scope } }
    }

    private fun <T> process(t: T, block: (TextProcessor) -> ((T) -> T)): T {
        val snapshot = synchronized(lock) {
            processors.values.filter { it.owner?.isActive != false }.map { it.processor }
        }.filter { it.enabled }
        var result = t
        for (processor in snapshot) {
            result = block(processor)(result)
        }
        return result
    }

    fun processText(block: () -> String): String = process(block.invoke()) { it::processText }
    fun processBookInformation(block: () -> BookInformation): BookInformation =
        process(block.invoke()) { it::processBookInformation }

    @Suppress("unused")
    suspend fun coroutineProcessBookInformation(block: suspend () -> BookInformation): BookInformation =
        process(block.invoke()) { processor ->
            {
                processor.processBookInformation(it)
            }
        }

    fun processBookVolumes(block: () -> BookVolumes): BookVolumes =
        process(block.invoke()) { it::processBookVolumes }

    fun processChapterContent(
        bookId: Identifier.Book,
        block: () -> ChapterContent
    ): ChapterContent =
        process(block.invoke()) { processor ->
            {
                processor.processChapterContent(
                    bookId, it, contentComponentRepository.createProcessor(it.content)
                )
            }
        }

    @Suppress("unused")
    suspend fun coroutineProcessChapterContent(
        bookId: Identifier.Book,
        block: suspend () -> ChapterContent
    ): ChapterContent = process(block.invoke()) { processor ->
        {
            processor.processChapterContent(
                bookId, it, contentComponentRepository.createProcessor(it.content)
            )
        }
    }

    fun processExploreBooksRow(exploreDisplayBook: ExploreDisplayBook): ExploreDisplayBook =
        process(exploreDisplayBook) { it::processExploreBooksRow }

    init {
        registerProcessors(
            "simplified_traditional_processor".ofId(Identifier::TextProcessor),
            simplifiedTraditionalProcessor
        )
        registerProcessors("format_repository".ofId(Identifier::TextProcessor), formatRepository)
    }
}
