package com.antshorttv.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProjectDeletionTest {
    @Test
    void requiresArchiveBeforeDeleting() throws Exception {
        Fixture fixture = fixture(ProjectStatus.IN_PROGRESS.name());

        assertThatThrownBy(() -> fixture.service().delete(9L, 1L, null))
            .isInstanceOf(BusinessException.class)
            .extracting(error -> ((BusinessException) error).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_ERROR);

        verify(fixture.projectMapper(), never()).updateById(any(ProjectEntity.class));
    }

    @Test
    void blocksDeletionWhenProjectEpisodesRemainInTheDramaLibrary() throws Exception {
        Fixture fixture = fixture(ProjectStatus.ARCHIVED.name());
        when(fixture.projectMapper().countActiveLibraryEpisodes(9L, 1L)).thenReturn(1L);

        assertThatThrownBy(() -> fixture.service().delete(9L, 1L, null))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("剧库");

        verify(fixture.projectMapper(), never()).updateById(any(ProjectEntity.class));
    }

    @Test
    void blocksDeletionWhileAiExecutionsAreActive() throws Exception {
        Fixture fixture = fixture(ProjectStatus.ARCHIVED.name());
        when(fixture.projectMapper().countActiveExecutions(9L, 1L)).thenReturn(1L);

        assertThatThrownBy(() -> fixture.service().delete(9L, 1L, null))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("AI 任务");

        verify(fixture.projectMapper(), never()).updateById(any(ProjectEntity.class));
    }

    @Test
    void softDeletesAnArchivedProject() throws Exception {
        Fixture fixture = fixture(ProjectStatus.ARCHIVED.name());

        fixture.service().delete(9L, 1L, null);

        assertThat(fixture.project().deletedAt).isNotNull();
        verify(fixture.projectMapper()).updateById(fixture.project());
    }

    private Fixture fixture(String status) throws Exception {
        Map<Class<?>, Object> dependencies = new HashMap<>();
        var constructor = ProjectService.class.getConstructors()[0];
        var service = (ProjectService) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
            .map(type -> dependencies.computeIfAbsent(type, org.mockito.Mockito::mock))
            .toArray());
        var resolver = (TenantContextResolver) dependencies.get(TenantContextResolver.class);
        var projectMapper = (ProjectMapper) dependencies.get(ProjectMapper.class);
        var project = new ProjectEntity();
        project.id = 1L;
        project.tenantId = 9L;
        project.name = "待删除项目";
        project.status = status;
        when(resolver.requireActiveMember(9L)).thenReturn(new TenantContext(7L, 9L, 3L, "OWNER"));
        when(projectMapper.selectByTenantIdAndId(9L, 1L)).thenReturn(project);
        return new Fixture(service, projectMapper, project);
    }

    private record Fixture(
        ProjectService service,
        ProjectMapper projectMapper,
        ProjectEntity project
    ) {
    }
}
