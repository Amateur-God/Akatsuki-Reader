package tachiyomi.domain.manga.interactor

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository

// AK -->
class UpdateScanlatorSettingsTest {

    @Test
    fun `changes started together each start from the other's result`() = runTest {
        var stored = Manga.create().copy(id = 1L)
        val repository = mockk<MangaRepository> {
            coEvery { getMangaById(1L) } answers { stored }
            coEvery { update(any()) } coAnswers {
                val update = firstArg<MangaUpdate>()
                // A slow write, so an unserialised second change would read the old value meanwhile
                delay(10)
                stored = stored.copy(blacklistedChapters = update.blacklistedChapters ?: stored.blacklistedChapters)
                true
            }
        }
        val interactor = UpdateScanlatorSettings(repository)

        withContext(Dispatchers.Default) {
            listOf("1.0@A", "2.0@B", "3.0@C")
                .map { key ->
                    async {
                        interactor.await(1L) { MangaUpdate(id = 1L, blacklistedChapters = it.blacklistedChapters + key) }
                    }
                }
                .awaitAll()
        }

        stored.blacklistedChapters.sorted() shouldBe listOf("1.0@A", "2.0@B", "3.0@C")
    }

    @Test
    fun `a change that returns null writes nothing`() = runTest {
        val repository = mockk<MangaRepository> {
            coEvery { getMangaById(1L) } returns Manga.create().copy(id = 1L)
        }

        UpdateScanlatorSettings(repository).await(1L) { null } shouldBe false
    }
}
// AK <--
