package net.bombonato.olympus.auth.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;

class TenantHierarchyTest {

    static Tenant tenant(String key, Tenant parent) {
        Tenant tenant = new Tenant();
        tenant.setId(UUID.randomUUID());
        tenant.setKey(key);
        tenant.setName(key.substring(0, 1).toUpperCase() + key.substring(1));
        tenant.setStatus(RecordStatus.ACTIVE);
        tenant.setParentTenantId(parent == null ? null : parent.getId());
        return tenant;
    }

    private final Tenant acme = tenant("acme", null);
    private final Tenant brazil = tenant("brazil", acme);
    private final Tenant sao = tenant("saopaulo", brazil);
    private final Tenant argentina = tenant("argentina", acme);
    private final Tenant zeta = tenant("zeta", null);

    private TenantHierarchy tree() {
        return TenantHierarchy.of(List.of(zeta, sao, brazil, argentina, acme));
    }

    private static List<String> keys(List<Tenant> tenants) {
        return tenants.stream().map(Tenant::getKey).toList();
    }

    @Test
    void ordersMastersBeforeTheirChildrenAlphabeticallyWithDepth() {
        List<TenantHierarchy.Node> order = tree().treeOrder();
        assertThat(order).extracting(n -> n.tenant().getKey())
                .containsExactly("acme", "argentina", "brazil", "saopaulo", "zeta");
        assertThat(order).extracting(TenantHierarchy.Node::depth).containsExactly(0, 1, 1, 2, 0);
        assertThat(tree().depth(sao.getId())).isEqualTo(2);
        assertThat(tree().children(acme.getId())).extracting(Tenant::getKey).containsExactly("argentina", "brazil");
        assertThat(tree().children(zeta.getId())).isEmpty();
    }

    @Test
    void walksAncestorsAndDescendants() {
        TenantHierarchy tree = tree();
        assertThat(keys(tree.ancestors(sao.getId()))).containsExactly("brazil", "acme");
        assertThat(tree.ancestors(UUID.randomUUID())).isEmpty();
        assertThat(keys(tree.descendants(acme.getId()))).containsExactly("argentina", "brazil", "saopaulo");
        assertThat(tree.withDescendants(Arrays.asList(brazil.getId(), null, UUID.randomUUID(), brazil.getId())))
                .containsExactly(brazil.getId(), sao.getId());
        assertThat(tree.find(acme.getId())).containsSame(acme);
        assertThat(tree.find(null)).isEmpty();
    }

    @Test
    void lockingAMasterBlocksEveryDescendantWithoutTouchingThem() {
        acme.setStatus(RecordStatus.LOCKED);
        TenantHierarchy tree = tree();
        assertThat(tree.isEffectivelyActive(sao.getId())).isFalse();
        assertThat(tree.blockingAncestor(sao.getId())).isSameAs(acme);
        assertThat(tree.effectiveStatus(brazil.getId())).isEqualTo(RecordStatus.LOCKED);
        assertThat(sao.getStatus()).isEqualTo(RecordStatus.ACTIVE);
        assertThat(tree.isEffectivelyActive(zeta.getId())).isTrue();

        acme.setStatus(RecordStatus.ACTIVE);
        assertThat(tree().isEffectivelyActive(sao.getId())).isTrue();
        assertThat(tree().blockingAncestor(sao.getId())).isNull();
    }

    @Test
    void lockingAChildDoesNotAffectTheMasterOrSiblings() {
        brazil.setStatus(RecordStatus.LOCKED);
        TenantHierarchy tree = tree();
        assertThat(tree.isEffectivelyActive(brazil.getId())).isFalse();
        assertThat(tree.isEffectivelyActive(sao.getId())).isFalse();
        assertThat(tree.blockingAncestor(sao.getId())).isSameAs(brazil);
        assertThat(tree.isEffectivelyActive(acme.getId())).isTrue();
        assertThat(tree.isEffectivelyActive(argentina.getId())).isTrue();
        assertThat(tree.isEffectivelyActive(UUID.randomUUID())).isFalse();
    }

    @Test
    void detectsCyclesOnWriteAndTreatsStoredCyclesAsBlocked() {
        TenantHierarchy tree = tree();
        assertThat(tree.wouldCreateCycle(acme.getId(), sao.getId())).isTrue();
        assertThat(tree.wouldCreateCycle(acme.getId(), acme.getId())).isTrue();
        assertThat(tree.wouldCreateCycle(sao.getId(), argentina.getId())).isFalse();
        assertThat(tree.wouldCreateCycle(acme.getId(), null)).isFalse();
        assertThat(tree.wouldCreateCycle(null, acme.getId())).isFalse();

        Tenant a = tenant("loop-a", null);
        Tenant b = tenant("loop-b", a);
        a.setParentTenantId(b.getId());
        TenantHierarchy looping = TenantHierarchy.of(List.of(a, b, zeta));
        assertThat(looping.reachesCycle(a.getId())).isTrue();
        assertThat(looping.reachesCycle(zeta.getId())).isFalse();
        assertThat(looping.isEffectivelyActive(b.getId())).isFalse();
        assertThat(looping.ancestors(a.getId())).extracting(Tenant::getKey).containsExactly("loop-b");
        assertThat(looping.descendants(a.getId())).extracting(Tenant::getKey).containsExactly("loop-b");
        assertThat(looping.treeOrder()).extracting(n -> n.tenant().getKey()).containsExactly("zeta", "loop-a", "loop-b");
    }

    @Test
    void toleratesMissingMastersNullsAndUnnamedTenants() {
        Tenant orphan = tenant("orphan", null);
        orphan.setParentTenantId(UUID.randomUUID());
        Tenant unnamed = tenant("unnamed", null);
        unnamed.setName(null);
        Tenant noKey = tenant("nokey", null);
        noKey.setKey(null);
        noKey.setName(null);
        Tenant noId = tenant("noid", null);
        noId.setId(null);
        List<Tenant> rows = new ArrayList<>(Arrays.asList(orphan, unnamed, noKey, noId, null));

        TenantHierarchy tree = TenantHierarchy.of(rows);
        assertThat(tree.treeOrder()).extracting(n -> n.tenant().getKey()).containsExactly(null, "unnamed", "orphan");
        assertThat(tree.depth(orphan.getId())).isZero();
        assertThat(tree.isEffectivelyActive(orphan.getId())).isTrue();
        assertThat(TenantHierarchy.of(null).treeOrder()).isEmpty();
    }
}
