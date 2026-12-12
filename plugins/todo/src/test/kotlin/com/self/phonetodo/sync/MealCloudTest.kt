package com.self.phonetodo.sync

import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.model.*
import com.self.toolbox.pluginapi.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class MealCloudTest {
    @get:Rule val storage = TemporaryFolder()
    @Test fun damagedCacheKeepsItsIdentityAndRecoversWithoutPublishingDifferentBytes() {
        val repo = MealRepository(storage.newFolder())
        val image = byteArrayOf(-1, -40, 1, -1, -39)
        val otherImage = byteArrayOf(-1, -40, 2, -1, -39)
        val name = "b-" + cloudHash(image)
        val photos = mutableMapOf<String, ByteArray>()
        val files = object : CloudFiles {
            override fun names() = photos.keys.toSet()
            override fun read(name: String) = photos.getValue(name)
            override fun put(name: String, bytes: ByteArray) { photos[name] = bytes }
            override fun checkActive() {}
        }
        repo.addCapturedMeal(MealType.LUNCH, image)
        val cloud = MealCloud { repo }
        val initial = cloud.snapshot()
        cloud.apply(initial, cloud.reconcile(initial, emptyList(), true, files, null)) {}
        val cache = requireNotNull(repo.imageFileFor(repo.data.value.records.single()))
        cache.writeBytes(otherImage)
        assertEquals(initial, cloud.snapshot())
        val interrupted = object : CloudFiles by files {
            override fun read(name: String): ByteArray = throw java.net.SocketTimeoutException()
        }
        assertTrue(runCatching { cloud.reconcile(initial, listOf(initial), false, interrupted, null) }
            .exceptionOrNull() is java.net.SocketTimeoutException)
        assertEquals(initial, cloud.reconcile(initial, listOf(initial), false, files, null))
        assertArrayEquals(image, cache.readBytes())
        assertTrue(cache.delete())
        assertEquals(initial, cloud.snapshot())
        assertEquals(initial, cloud.reconcile(initial, listOf(initial), true, files, null))
        assertArrayEquals(image, cache.readBytes())
        assertEquals(setOf(name), photos.keys)
        photos[name] = otherImage
        assertTrue(runCatching { cloud.reconcile(initial, listOf(initial), false, files, initial) }
            .exceptionOrNull() is CloudIssue)
        assertArrayEquals(image, cache.readBytes())
    }

    @Test fun missingLocalPhotoStopsPublicationAndRetainsRecord() {
        val repo = MealRepository(storage.newFolder())
        val row = repo.addCapturedMeal(MealType.DINNER, byteArrayOf(1))
        assertTrue(requireNotNull(repo.imageFileFor(row)).delete())
        val files = object : CloudFiles {
            override fun names() = emptySet<String>()
            override fun read(name: String): ByteArray = error("unexpected download")
            override fun put(name: String, bytes: ByteArray) = error("unexpected upload")
            override fun checkActive() {}
        }
        val cloud = MealCloud { repo }
        val before = cloud.snapshot()
        val error = runCatching { cloud.reconcile(before, emptyList(), true, files, null) }.exceptionOrNull()
        assertTrue(error is CloudIssue && error.hint.contains("照片缺失"))
        assertEquals(row, repo.data.value.records.single())
    }

    @Test fun sharedPhotoIsUploadedOnceAndCanBeRetriedAndRestoredOnCleanDevice() {
        val photos = mutableMapOf<String, ByteArray>()
        var uploads = 0
        val files = object : CloudFiles {
            override fun names() = photos.keys.toSet()
            override fun read(name: String) = photos.getValue(name).also { check(cloudHash(it) == name.drop(2)) }
            override fun put(name: String, bytes: ByteArray) { uploads++; photos[name] = bytes }
            override fun checkActive() {}
        }
        val jpeg = ByteArrayOutputStream().apply { ImageIO.write(BufferedImage(4, 5, BufferedImage.TYPE_INT_RGB), "jpg", this) }.toByteArray()
        val source = MealRepository(storage.newFolder())
        val current = source.addCapturedMeal(MealType.LUNCH, jpeg, note = "午餐")
        val breakfast = source.addCapturedMeal(MealType.BREAKFAST, jpeg, idOverride = "abc")
        val data = source.data.value
        val analysis = MealAnalysis(mealId = breakfast.id, summary = "已有分析", confirmed = true)
        source.driveReplace(data, data.copy(records = listOf(current, breakfast.copy(analysis = analysis))))
        val a = MealCloud { source }
        val local = a.snapshot()
        val merged = a.reconcile(local, emptyList(), true, files, null)
        a.apply(local, merged) {}
        assertEquals(1, uploads)
        assertFalse(merged.toString().contains("localImageName"))
        assertFalse(merged.toString().contains("dotOwner"))
        val folderB = storage.newFolder()
        val target = MealRepository(folderB)
        val b = MealCloud { target }
        val empty = b.snapshot()
        val key = photos.keys.single()
        photos[key] = byteArrayOf(1)
        assertTrue(runCatching { b.reconcile(empty, listOf(merged), true, files, null) }.isFailure)
        assertEquals(empty, b.snapshot())
        photos[key] = jpeg
        b.apply(empty, b.reconcile(empty, listOf(merged), true, files, null)) {}
        val reload = MealRepository(folderB)
        assertEquals(analysis, reload.data.value.records.single { it.id == breakfast.id }.analysis)
        val file = reload.imageFileFor(reload.data.value.records.single { it.id == current.id })!!
        assertEquals(5, ImageIO.read(file).height)
        assertEquals(1, uploads)
        target.deleteMeal(current.id)
        val deleted = b.reconcile(b.snapshot(), listOf(merged), false, files, null)
        val back = a.reconcile(a.snapshot(), listOf(deleted), false, files, null)
        a.apply(a.snapshot(), back) {}
        assertEquals(1, source.data.value.activeRecords().size)
        a.apply(a.snapshot(), a.reconcile(a.snapshot(), listOf(back), false, files, merged)) {}
        assertEquals(2, source.data.value.activeRecords().size)
    }
}
