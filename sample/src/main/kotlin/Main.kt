import io.github.kzotin.portablememory.BundleExporter
import io.github.kzotin.portablememory.BundleImporter
import io.github.kzotin.portablememory.BundleValidator
import io.github.kzotin.portablememory.PortableSigningKey
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import kotlin.io.path.createTempDirectory

/** Moves notes between two apps, then deletes one note in both. */
fun main() = runBlocking {
    val folder = createTempDirectory("portable-memory-sample").toOkioPath()
    val key = PortableSigningKey.generate()
    val trusted = listOf(key.verifyingKey)

    val phone = NoteStore()
    phone.add("n1", "Alice prefers tea.")
    phone.add("n2", "The meeting is on Friday.")
    val first = folder / "first.mem"
    BundleExporter().export(phone, first, signingKey = key)

    val result = BundleValidator().validate(first, trustedKeys = trusted)
    check(result.ok) { result.issues }

    val laptop = NoteStore()
    BundleImporter().importBundle(laptop, first, trustedKeys = trusted)
    println("The laptop has: ${laptop.notes.values.map { it.text }}")
    check(laptop.notes.keys == phone.notes.keys)

    phone.delete("n2")
    val second = folder / "second.mem"
    BundleExporter().export(phone, second, signingKey = key)
    BundleImporter().importBundle(laptop, second, trustedKeys = trusted)
    // The old bundle still has the deleted note. The tombstone keeps it away.
    BundleImporter().importBundle(laptop, first, trustedKeys = trusted)
    println("After the deletion it has: ${laptop.notes.values.map { it.text }}")
    check(laptop.notes.keys == setOf("n1"))

    println("The bundles are in $folder")
}
