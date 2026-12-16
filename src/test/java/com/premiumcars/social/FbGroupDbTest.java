package com.premiumcars.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.catalog.service.CarService;
import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.importing.ImportedCar;
import com.premiumcars.social.FbGroupDtos.FbGroup;
import com.premiumcars.social.FbGroupDtos.FbGroupRequest;
import com.premiumcars.social.FbGroupDtos.FbGroupShare;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class FbGroupDbTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    FbGroupService service;

    @Autowired
    CarService carService;

    @Autowired
    JdbcClient jdbc;

    private long newCar() {
        String ref = "FG" + UUID.randomUUID().toString().substring(0, 8);
        return carService.createDraft(new ImportedCar(ref, null,
                CarSpecs.builder().title("Kia K5").make("Kia").model("K5").year(2022).mileageKm(31000).build(),
                new BigDecimal("15000"), "EUR", List.of(), List.of()), CarSource.AUTOWINI,
                "https://www.autowini.com/goods/detail?listingId=" + ref).id();
    }

    private FbGroup newGroup(String name, boolean active, int order) {
        return service.create(new FbGroupRequest(name, "https://m.facebook.com/groups/" + UUID.randomUUID() + "/",
                null, active, order));
    }

    @Test
    void testCreate_ValidRequest_NormalisedAndListed() {
        String id = UUID.randomUUID().toString();
        FbGroup g = service.create(new FbGroupRequest("  Cars BG ", "https://m.facebook.com/groups/" + id + "/?x=1",
                " note ", null, null));

        assertThat(g.name()).isEqualTo("Cars BG");
        assertThat(g.url()).isEqualTo("https://www.facebook.com/groups/" + id);
        assertThat(g.note()).isEqualTo("note");
        assertThat(g.active()).isTrue();
        assertThat(g.sortOrder()).isZero();
        assertThat(g.shares()).isZero();
        assertThat(service.groups()).extracting(FbGroup::id).contains(g.id());
    }

    @Test
    void testCreate_InvalidFields_BadRequest() {
        assertThatThrownBy(() -> service.create(new FbGroupRequest(" ", "https://www.facebook.com/groups/1", null,
                true, 0))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.create(new FbGroupRequest("x".repeat(151),
                "https://www.facebook.com/groups/1", null, true, 0))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.create(new FbGroupRequest("A", "https://example.com/groups/1", null, true,
                0))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.create(new FbGroupRequest("A", "https://www.facebook.com/groups/1",
                "n".repeat(501), true, 0))).isInstanceOf(BadRequestException.class);
    }

    @Test
    void testCreate_SameUrlInOtherSpelling_BadRequest() {
        String id = UUID.randomUUID().toString();
        service.create(new FbGroupRequest("A", "https://www.facebook.com/groups/" + id, null, true, 0));

        assertThatThrownBy(() -> service.create(new FbGroupRequest("B", "https://m.facebook.com/groups/" + id + "/",
                null, true, 0))).isInstanceOf(BadRequestException.class);
    }

    @Test
    void testUpdate_ChangeFields_Saved() {
        FbGroup g = newGroup("Old", true, 0);
        String id = UUID.randomUUID().toString();

        FbGroup u = service.update(g.id(), new FbGroupRequest("New", "https://www.facebook.com/groups/" + id, "n",
                false, 5));

        assertThat(u.name()).isEqualTo("New");
        assertThat(u.url()).endsWith(id);
        assertThat(u.note()).isEqualTo("n");
        assertThat(u.active()).isFalse();
        assertThat(u.sortOrder()).isEqualTo(5);
    }

    @Test
    void testUpdate_SameUrlOfItself_Allowed() {
        FbGroup g = newGroup("Same", true, 0);

        FbGroup u = service.update(g.id(), new FbGroupRequest("Renamed", g.url(), null, true, 0));

        assertThat(u.name()).isEqualTo("Renamed");
    }

    @Test
    void testUpdate_UrlOfAnotherGroup_BadRequest() {
        FbGroup a = newGroup("A", true, 0);
        FbGroup b = newGroup("B", true, 0);

        assertThatThrownBy(() -> service.update(b.id(), new FbGroupRequest("B", a.url(), null, true, 0)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void testUpdate_UnknownGroup_NotFound() {
        assertThatThrownBy(() -> service.update(-1, new FbGroupRequest("A", "https://www.facebook.com/groups/9",
                null, true, 0))).isInstanceOf(NotFoundException.class);
    }

    @Test
    void testDelete_GroupWithShares_RemovedWithItsShares() {
        long car = newCar();
        FbGroup g = newGroup("Gone", true, 0);
        service.markShared(car, g.id(), "admin");

        service.delete(g.id());

        assertThat(service.groups()).extracting(FbGroup::id).doesNotContain(g.id());
        assertThat(jdbc.sql("SELECT count(*) FROM fb_group_share WHERE group_id = :g").param("g", g.id())
                .query(Long.class).single()).isZero();
        assertThatThrownBy(() -> service.delete(g.id())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void testShares_ActiveGroupsOnly_WithThisCarsShare() {
        long car = newCar();
        FbGroup shared = newGroup("Shared", true, -100);
        FbGroup open = newGroup("Open", true, -99);
        FbGroup off = newGroup("Off", false, -98);
        service.markShared(car, shared.id(), "admin");

        List<FbGroupShare> list = service.shares(car);

        assertThat(list).extracting(FbGroupShare::groupId).contains(shared.id(), open.id()).doesNotContain(off.id());
        assertThat(list.indexOf(list.stream().filter(s -> s.groupId() == shared.id()).findFirst().orElseThrow()))
                .isLessThan(list.indexOf(list.stream().filter(s -> s.groupId() == open.id()).findFirst()
                        .orElseThrow()));
        FbGroupShare s = list.stream().filter(x -> x.groupId() == shared.id()).findFirst().orElseThrow();
        assertThat(s.sharedAt()).isNotNull();
        assertThat(s.sharedBy()).isEqualTo("admin");
        FbGroupShare o = list.stream().filter(x -> x.groupId() == open.id()).findFirst().orElseThrow();
        assertThat(o.sharedAt()).isNull();
        assertThat(o.sharedBy()).isNull();
    }

    @Test
    void testShares_UnknownCar_NotFound() {
        assertThatThrownBy(() -> service.shares(-1)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void testMarkShared_Twice_KeepsFirstTimeAndCountsShares() {
        long car = newCar();
        FbGroup g = newGroup("Twice", true, 0);

        FbGroupShare first = service.markShared(car, g.id(), "admin");
        FbGroupShare second = service.markShared(car, g.id(), "other");

        assertThat(second.sharedAt()).isEqualTo(first.sharedAt());
        assertThat(second.sharedBy()).isEqualTo("admin");
        assertThat(service.groups().stream().filter(x -> x.id() == g.id()).findFirst().orElseThrow().shares())
                .isEqualTo(1);
    }

    @Test
    void testMarkShared_UnknownCarOrGroup_NotFound() {
        long car = newCar();
        FbGroup g = newGroup("X", true, 0);

        assertThatThrownBy(() -> service.markShared(-1, g.id(), "admin")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.markShared(car, -1, "admin")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void testUnmark_SharedCar_RecordRemoved() {
        long car = newCar();
        FbGroup g = newGroup("Unmark", true, 0);
        service.markShared(car, g.id(), "admin");

        service.unmark(car, g.id());

        FbGroupShare s = service.shares(car).stream().filter(x -> x.groupId() == g.id()).findFirst().orElseThrow();
        assertThat(s.sharedAt()).isNull();
        service.unmark(car, g.id());
        assertThatThrownBy(() -> service.unmark(-1, g.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.unmark(car, -1)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void testDeleteCar_WithShares_SharesCascade() {
        long car = newCar();
        FbGroup g = newGroup("Cascade", true, 0);
        service.markShared(car, g.id(), "admin");

        carService.delete(car);

        assertThat(service.groups().stream().filter(x -> x.id() == g.id()).findFirst().orElseThrow().shares())
                .isZero();
    }
}
