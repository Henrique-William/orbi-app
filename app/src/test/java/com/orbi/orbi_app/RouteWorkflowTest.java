package com.orbi.orbi_app;

import static org.junit.Assert.*;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.orbi.orbi_app.data.RouteRepository;
import com.orbi.orbi_app.data.local.RouteLocalStore;
import com.orbi.orbi_app.model.Route;
import com.orbi.orbi_app.model.RouteStatus;
import com.orbi.orbi_app.model.Waypoint;
import com.orbi.orbi_app.model.WaypointStatus;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
public class RouteWorkflowTest {

    private Context context;
    private RouteLocalStore localStore;
    private RouteRepository repository;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        localStore = RouteLocalStore.getInstance(context);
        localStore.clearAll();
        repository = RouteRepository.getInstance();
        repository.resetForNewSession();
    }

    @Test
    public void testEmptyWaypointsIsNotHandled() {
        Route route = new Route("1", "ROTA-01", "driver_1", RouteStatus.ASSIGNED, 30, new ArrayList<>());
        assertFalse("Rota sem paradas não deve ser considerada concluída/tratada", route.areAllWaypointsHandled());
        assertNull("Não deve retornar próxima parada em rota vazia", route.getNextPendingWaypoint());
    }

    @Test
    public void testRouteAcceptsCustomNameAndFallbackCode() {
        Route route = new Route("15", "ROTA-ORBI-15", "Rota Zona Sul - Manhã", "driver_1",
                RouteStatus.ASSIGNED, 25, new ArrayList<>());
        assertTrue(route.hasCustomName());
        assertEquals("Rota Zona Sul - Manhã", route.getName());
        assertEquals("Rota Zona Sul - Manhã", route.getDisplayName());
        assertEquals("Rota Zona Sul - Manhã", route.getCode());

        // Atualizar nome da rota no app
        route.setName("Rota Expressa Centro");
        assertEquals("Rota Expressa Centro", route.getName());
        assertEquals("Rota Expressa Centro", route.getDisplayName());

        // Limpar nome volta para o código padrão
        route.setName("");
        assertFalse(route.hasCustomName());
        assertNull(route.getName());
        assertEquals("ROTA-ORBI-15", route.getDisplayName());
    }

    @Test
    public void testDynamicRealEstimatedTimeUpdatesAsRouteProgresses() {
        List<Waypoint> waypoints = new ArrayList<>();
        // 3 paradas reais em São Paulo (distantes vários km entre si)
        waypoints.add(new Waypoint(101L, "10", 1, "Av. Paulista, 1578", -23.5614, -46.6559, WaypointStatus.AT_PICKUP));
        waypoints.add(new Waypoint(102L, "10", 2, "Av. Brigadeiro Faria Lima, 3477", -23.5855, -46.6811, WaypointStatus.AT_PICKUP));
        waypoints.add(new Waypoint(103L, "10", 3, "Av. das Nações Unidas, 12555", -23.6080, -46.6970, WaypointStatus.AT_PICKUP));

        Route route = new Route("10", "Rota Sul", "driver_1", RouteStatus.IN_PROGRESS, 15, waypoints);
        repository.addOrUpdateRouteInCache(route);

        // Calcula estimativa real com base nas 3 paradas pendentes
        int fullEstimateSec = route.calculateRealEstimateFromWaypointsSeconds(-23.5505, -46.6333);
        route.setEstimatedDurationSeconds(fullEstimateSec);
        localStore.saveEstimatedDurationSeconds("10", fullEstimateSec);

        assertTrue("Estimativa real para 3 paradas deve ser maior que zero", fullEstimateSec > 300);

        // Conclui a parada 1: a estimativa dinâmica deve diminuir para refletir apenas as paradas 2 e 3
        waypoints.get(0).setStatus(WaypointStatus.DELIVERED);
        int remainingEstimateSec = route.calculateRealEstimateFromWaypointsSeconds(-23.5614, -46.6559);
        repository.updateDynamicRouteEstimate(context, "10", remainingEstimateSec);

        assertTrue("Estimativa dinâmica deve reduzir após concluir parada",
                remainingEstimateSec < fullEstimateSec);

        RouteLocalStore.RouteMetricsRecord stored = localStore.getMetrics("10");
        assertNotNull(stored);
        assertEquals(Integer.valueOf(remainingEstimateSec), stored.estimatedDurationSeconds);
        assertNull("Enquanto não concluída, a coluna de tempo concluído deve ser null", stored.completedDurationSeconds);
    }

    @Test
    public void testNavigationTimeIsCountedAndCompletedDurationColumnIsImmutable() {
        List<Waypoint> waypoints = new ArrayList<>();
        waypoints.add(new Waypoint(101L, "77", 1, "Av. Paulista, 1000", -23.56, -46.65, WaypointStatus.AT_PICKUP));
        Route route = new Route("77", "Rota Centro", "driver_1", RouteStatus.IN_PROGRESS, 20, waypoints);
        repository.addOrUpdateRouteInCache(route);

        // Simula uso da tela de navegação por 125 segundos (2 min 5 s)
        repository.addNavigationElapsedMillis(context, "77", 60_000L);
        repository.addNavigationElapsedMillis(context, "77", 65_000L);

        assertEquals(125L, route.getNavigationElapsedSeconds());
        assertNull("Antes de concluir a rota, completedDurationSeconds deve ser null",
                route.getCompletedDurationSeconds());

        // Conclui a entrega e finaliza a rota
        waypoints.get(0).setStatus(WaypointStatus.DELIVERED);
        repository.completeRoute(context, "77");

        assertEquals(RouteStatus.COMPLETED, route.getStatus());
        assertTrue(route.isCompletedDurationRecorded());
        assertEquals(Long.valueOf(125L), route.getCompletedDurationSeconds());
        assertEquals("2 min 5 s", route.getFormattedCompletedDuration());

        RouteLocalStore.RouteMetricsRecord recordAfterComplete = localStore.getMetrics("77");
        assertNotNull(recordAfterComplete);
        assertEquals(Long.valueOf(125L), recordAfterComplete.completedDurationSeconds);

        // Tentativa de alterar o tempo de conclusão ou adicionar mais tempo de navegação após concluída:
        // Deve ser estritamente IMUTÁVEL tanto no modelo quanto na coluna do SQLite
        boolean mutatedInModel = route.recordCompletedDuration(999L);
        boolean mutatedInDb = localStore.recordCompletedDurationSeconds("77", 999L);
        repository.addNavigationElapsedMillis(context, "77", 50_000L);

        assertFalse("Não deve permitir alterar completedDurationSeconds no modelo após registrado", mutatedInModel);
        assertFalse("Não deve permitir alterar completed_duration_seconds no banco após registrado", mutatedInDb);
        assertEquals(Long.valueOf(125L), route.getCompletedDurationSeconds());
        assertEquals(Long.valueOf(125L), localStore.getMetrics("77").completedDurationSeconds);
    }

    @Test
    public void testWaypointsStatusDetection() {
        List<Waypoint> waypoints = new ArrayList<>();
        waypoints.add(new Waypoint(101L, "1", 1, "Av. Paulista, 1000", -23.56, -46.65, WaypointStatus.AT_PICKUP));
        waypoints.add(new Waypoint(102L, "1", 2, "Rua Augusta, 500", -23.55, -46.65, WaypointStatus.AT_PICKUP));

        Route route = new Route("1", "ROTA-01", "driver_1", RouteStatus.ASSIGNED, 30, waypoints);
        assertFalse("Com paradas AT_PICKUP, areAllWaypointsHandled deve ser false", route.areAllWaypointsHandled());
        assertEquals(101L, route.getNextPendingWaypoint().getDeliveryId());

        // Avança parada 1 para DELIVERED
        waypoints.get(0).setStatus(WaypointStatus.DELIVERED);
        assertFalse(route.areAllWaypointsHandled());
        assertEquals("Deve avançar para a parada 2", 102L, route.getNextPendingWaypoint().getDeliveryId());

        // Avança parada 2 para CANCELLED
        waypoints.get(1).setStatus(WaypointStatus.CANCELLED);
        assertTrue("Todas tratadas (DELIVERED e CANCELLED)", route.areAllWaypointsHandled());
        assertNull("Nenhuma parada pendente restante", route.getNextPendingWaypoint());
    }

    @Test
    public void testPostponeWaypointMovesToEndOfQueue() {
        List<Waypoint> waypoints = new ArrayList<>();
        waypoints.add(new Waypoint(100L, "1", 1, "Ponto Partida P", -23.57, -46.66, WaypointStatus.AT_PICKUP));
        waypoints.add(new Waypoint(101L, "1", 2, "Ponto 1", -23.56, -46.65, WaypointStatus.AT_PICKUP));
        waypoints.add(new Waypoint(102L, "1", 3, "Ponto 2", -23.55, -46.65, WaypointStatus.AT_PICKUP));
        waypoints.add(new Waypoint(103L, "1", 4, "Ponto Retorno C", -23.54, -46.64, WaypointStatus.AT_PICKUP));

        Route route = new Route("1", "ROTA-01", "driver_1", RouteStatus.IN_PROGRESS, 30, waypoints);

        // Pontos de partida e retorno não podem ser adiados
        assertFalse(route.postponeWaypoint(100L));
        assertFalse(route.postponeWaypoint(103L));

        // Pula o ponto de entrega 1 para o final da fila de entregas (antes do ponto de retorno C)
        boolean postponed = route.postponeWaypoint(101L);
        assertTrue(postponed);

        assertEquals("Primeiro da fila deve ser a partida P", 100L, route.getWaypoints().get(0).getDeliveryId());
        assertEquals("Segunda parada agora deve ser a entrega 2", 102L, route.getWaypoints().get(1).getDeliveryId());
        assertEquals("Terceira parada agora deve ser a entrega 1 adiada", 101L, route.getWaypoints().get(2).getDeliveryId());
        assertEquals("Última parada deve continuar sendo o retorno C", 103L, route.getWaypoints().get(3).getDeliveryId());
    }

    @Test
    public void testButtonWorkflowResolution() {
        // Cenário 1: Rota ainda não iniciada (ASSIGNED)
        List<Waypoint> waypoints1 = new ArrayList<>();
        waypoints1.add(new Waypoint(101L, "1", 1, "Ponto 1", -23.56, -46.65, WaypointStatus.AT_PICKUP));
        Route routeNotStarted = new Route("1", "ROTA-01", "driver_1", RouteStatus.ASSIGNED, 30, waypoints1);

        assertFalse(routeNotStarted.areAllWaypointsHandled());
        assertEquals(RouteStatus.ASSIGNED, routeNotStarted.getStatus());
        // Deve exibir: "Iniciar rota"

        // Cenário 2: Rota em andamento (IN_PROGRESS)
        Route routeInProgress = new Route("2", "ROTA-02", "driver_1", RouteStatus.IN_PROGRESS, 30, waypoints1);
        assertFalse(routeInProgress.areAllWaypointsHandled());
        assertEquals(RouteStatus.IN_PROGRESS, routeInProgress.getStatus());
        // Deve exibir: "Continuar rota", retomando do ponto pendente:
        assertEquals(101L, routeInProgress.getNextPendingWaypoint().getDeliveryId());

        // Cenário 3: Todas as paradas tratadas
        waypoints1.get(0).setStatus(WaypointStatus.DELIVERED);
        assertTrue(routeInProgress.areAllWaypointsHandled());
        // Deve exibir: "Concluir rota"
    }

    @Test
    public void testFormatEstimateMinutesPatterns() {
        // Menos de 60m: formato em minutos
        assertEquals("15 min", Route.formatEstimateMinutes(15));
        assertEquals("45 min", Route.formatEstimateMinutes(45));
        assertEquals("59 min", Route.formatEstimateMinutes(59));

        // A partir de 60m: formato em horas
        assertEquals("1h", Route.formatEstimateMinutes(60));
        assertEquals("1h 15min", Route.formatEstimateMinutes(75));
        assertEquals("2h", Route.formatEstimateMinutes(120));
        assertEquals("2h 5min", Route.formatEstimateMinutes(125));

        // A partir de 24h: formato em dias
        assertEquals("1d", Route.formatEstimateMinutes(1440));
        assertEquals("1d 1h", Route.formatEstimateMinutes(1500));
        assertEquals("1d 1h 15min", Route.formatEstimateMinutes(1515));
        assertEquals("1d 45min", Route.formatEstimateMinutes(1485));
        assertEquals("2d", Route.formatEstimateMinutes(2880));
        assertEquals("3d 5h", Route.formatEstimateMinutes(3 * 1440 + 5 * 60));
    }
}
