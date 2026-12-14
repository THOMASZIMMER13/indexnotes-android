package fr.tzimmer.indexnotes.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MergeTest {
  private val base = "# Courses\n- [ ] Pain\n- [ ] Lait\n\n# Travail\nRéunion lundi"

  @Test
  fun `changes on different lines of both devices are both kept`() {
    val mine = "# Courses\n- [x] Pain\n- [ ] Lait\n\n# Travail\nRéunion lundi"
    val theirs = "# Courses\n- [ ] Pain\n- [ ] Lait\n\n# Travail\nRéunion lundi à 10 h\nAppeler Paul"

    assertEquals(
      "# Courses\n- [x] Pain\n- [ ] Lait\n\n# Travail\nRéunion lundi à 10 h\nAppeler Paul",
      merge3(base, mine, theirs),
    )
  }

  @Test
  fun `lines added at both ends, or the same change twice, merge`() {
    assertEquals("Avant\n$base\nAprès", merge3(base, "Avant\n$base", "$base\nAprès"))
    val same = base.replace("Lait", "Lait demi-écrémé")
    assertEquals(same, merge3(base, same, same))
    assertEquals(same, merge3(base, base, same))
  }

  @Test
  fun `the same line changed differently on each device is not merged`() {
    assertNull(merge3(base, base.replace("Lait", "Lait d'avoine"), base.replace("Lait", "Lait entier")))
    assertNull(merge3(base, base.replace("- [ ] Lait\n", ""), base.replace("Lait", "Lait entier")))
  }

  @Test
  fun `the comparison of two versions says what was added and removed`() {
    val diff = lineDiff("Pain\nLait\nBeurre", "Pain\nBeurre\nOeufs")

    assertEquals(
      listOf(
        DiffLine(DiffKind.SAME, "Pain"),
        DiffLine(DiffKind.REMOVED, "Lait"),
        DiffLine(DiffKind.SAME, "Beurre"),
        DiffLine(DiffKind.ADDED, "Oeufs"),
      ),
      diff,
    )
  }
}
