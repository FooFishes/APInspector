package work.foofish.apinspector.apifox.data

import kotlinx.collections.immutable.persistentListOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import work.foofish.apinspector.apifox.ApifoxProject
import work.foofish.apinspector.apifox.ApifoxTeam

class GroupByTeamTest {
    @Test
    fun `groups projects in team order and skips teams without projects`() {
        val teams = listOf(TeamDto(1, "Alpha"), TeamDto(2, "Empty"), TeamDto(3, "Beta"))
        val projects =
            listOf(
                ProjectDto(10, "Gateway", teamId = 3),
                ProjectDto(11, "Petstore", description = "示例", teamId = 1),
                ProjectDto(12, "Billing", teamId = 3),
            )
        assertEquals(
            listOf(
                ApifoxTeam(1, "Alpha", persistentListOf(ApifoxProject(11, "Petstore", "示例"))),
                ApifoxTeam(3, "Beta", persistentListOf(ApifoxProject(10, "Gateway", ""), ApifoxProject(12, "Billing", ""))),
            ),
            groupByTeam(teams, projects),
        )
    }

    @Test
    fun `uses the team embedded in a project when the team is not listed`() {
        val projects =
            listOf(
                ProjectDto(10, "Shared", team = TeamRefDto(7, "Partner")),
                ProjectDto(11, "Also shared", team = TeamRefDto(7, "Partner")),
            )
        assertEquals(
            listOf(ApifoxTeam(7, "Partner", persistentListOf(ApifoxProject(10, "Shared", ""), ApifoxProject(11, "Also shared", "")))),
            groupByTeam(emptyList(), projects),
        )
    }
}
