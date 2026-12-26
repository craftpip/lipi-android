package pe.boniface.lipi.ui

import com.google.common.truth.Truth.assertThat
import pe.boniface.lipi.core.models.Catalog
import pe.boniface.lipi.engine.ServerModelInfo
import pe.boniface.lipi.engine.ServerModelInfo.Place
import org.junit.Test

class ModelsPageTest {
    // The same letters as the desktop app's accuracyGrade.
    @Test
    fun gradesAsTheDesktopDoes() {
        assertThat(listOf(3.1, 3.5, 4.5, 5.0, 9.0, 12.0, 25.0, 29.9, 30.0, null).map(::gradeLabel))
            .containsExactly("A+", "A", "A−", "B+", "B−", "C+", "D", "D", "F", "?").inOrder()
        assertThat(listOf(1.2, 2.0, 5.0, 19.0, 60.0, null).map(::speedLevel)).containsExactly(4, 3, 2, 1, 0, 0).inOrder()
    }

    @Test
    fun everyPhoneModelIsMeasured() {
        assertThat(Catalog.all.map(::phoneError)).doesNotContain(null)
    }

    @Test
    fun everyModelIsListedAndTheBestComeFirst() {
        fun model(name: String, place: Place = Place.REMOTE, error: Double? = null, curated: Boolean = true, missing: List<String> = emptyList(), recommended: Boolean = false) =
            ServerModelInfo(name, name, place = place, error = error, curated = curated, missing = missing, recommended = recommended)
        val models = listOf(
            model("Used", Place.ACTIVE), model("Coming", Place.DOWNLOADING), model("Weak", error = 12.0), model("Strong", error = 3.0),
            model("Picked", error = 6.0, recommended = true), model("Deaf", missing = listOf("hi")), model("Whisper Odd", curated = false),
        )

        val all = groupServerModels(models, "")
        assertThat(all.yours.map { it.name }).containsExactly("Used", "Coming").inOrder()
        assertThat(all.fits.map { it.name }).containsExactly("Picked", "Strong", "Weak", "Deaf").inOrder()
        assertThat(all.untested.map { it.name }).containsExactly("Whisper Odd")

        val found = groupServerModels(models, "odd whis")
        assertThat(found.untested.map { it.name }).containsExactly("Whisper Odd")
        assertThat(found.yours + found.fits).isEmpty()
    }
}
