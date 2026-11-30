package com.orbi.orbi_app.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.orbi.orbi_app.data.local.RouteLocalStore;
import com.orbi.orbi_app.data.remote.ApiClient;
import com.orbi.orbi_app.data.remote.OrbiApiService;
import com.orbi.orbi_app.data.remote.dto.DeliveryDetailsDto;
import com.orbi.orbi_app.data.remote.dto.DeliveryDto;
import com.orbi.orbi_app.data.remote.dto.DirectionsResponseDto;
import com.orbi.orbi_app.data.remote.dto.RouteResponseDto;
import com.orbi.orbi_app.data.remote.dto.RouteUpdateDto;
import com.orbi.orbi_app.model.Route;
import com.orbi.orbi_app.model.RouteStatus;
import com.orbi.orbi_app.model.Waypoint;
import com.orbi.orbi_app.model.WaypointStatus;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class RouteRepository {
    private static RouteRepository instance;
    private final List<Route> cachedRoutes = new ArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final OkHttpClient routingHttpClient = new OkHttpClient();

    private RouteRepository() {
        cachedRoutes.clear();
    }

    public static synchronized RouteRepository getInstance() {
        if (instance == null) {
            instance = new RouteRepository();
        }
        return instance;
    }

    public synchronized void resetForNewSession() {
        cachedRoutes.clear();
    }

    public synchronized void addOrUpdateRouteInCache(Route route) {
        if (route == null || route.getId() == null) return;
        updateCacheRoute(route.getId(), route);
    }

    /**
     * Sincroniza rotas reais via GET /api/route da Orbi API, filtrando pelo motorista autenticado.
     */
    public void fetchRoutesFromApi(Context context, RepositoryCallback<List<Route>> callback) {
        SessionManager sessionManager = new SessionManager(context);
        String currentDriverUserId = sessionManager.getDriverUserId();

        OrbiApiService service = ApiClient.getApiService(context);
        service.getRoutes().enqueue(new Callback<List<RouteResponseDto>>() {
            @Override
            public void onResponse(Call<List<RouteResponseDto>> call, Response<List<RouteResponseDto>> response) {
                if (response.isSuccessful() && response.body() != null) {
                    List<RouteResponseDto> dtos = response.body();
                    List<Route> convertedRoutes = new ArrayList<>();

                    for (RouteResponseDto dto : dtos) {
                        // Filtragem por motorista: exibe SOMENTE rotas atribuídas para ele
                        if (!TextUtils.isEmpty(currentDriverUserId)) {
                            if (dto.getDriverInfo() == null
                                    || TextUtils.isEmpty(dto.getDriverInfo().getUserId())
                                    || !dto.getDriverInfo().getUserId().equalsIgnoreCase(currentDriverUserId)) {
                                continue;
                            }
                        }
                        Route r = convertDtoToRoute(dto, context);
                        convertedRoutes.add(r);
                    }

                    cachedRoutes.clear();
                    cachedRoutes.addAll(convertedRoutes);

                    if (callback != null) {
                        mainHandler.post(() -> callback.onSuccess(getRoutes(RouteStatus.ALL)));
                    }

                    // Busca as paradas reais de cada rota em /api/deliveries/route/{routeId}
                    for (Route r : convertedRoutes) {
                        fetchDeliveriesByRouteIdFromApi(context, r.getId(), new RepositoryCallback<List<Waypoint>>() {
                            @Override
                            public void onSuccess(List<Waypoint> waypoints) {
                                if (callback != null) {
                                    mainHandler.post(() -> callback.onSuccess(getRoutes(RouteStatus.ALL)));
                                }
                            }

                            @Override
                            public void onError(String message) {
                            }
                        });
                    }
                } else {
                    String errorMsg = "Orbi API retornou erro HTTP " + response.code();
                    if (callback != null) mainHandler.post(() -> callback.onError(errorMsg));
                }
            }

            @Override
            public void onFailure(Call<List<RouteResponseDto>> call, Throwable t) {
                String errorMsg = "Falha de conexão com a API: " + t.getMessage();
                if (callback != null) mainHandler.post(() -> callback.onError(errorMsg));
            }
        });
    }

    /**
     * Consulta detalhes da rota específica via GET /api/route/{id} da Orbi API.
     */
    public void fetchRouteByIdFromApi(Context context, String routeId, RepositoryCallback<Route> callback) {
        long numericId = parseNumericId(routeId);
        OrbiApiService service = ApiClient.getApiService(context);

        service.getRouteById(numericId).enqueue(new Callback<RouteResponseDto>() {
            @Override
            public void onResponse(Call<RouteResponseDto> call, Response<RouteResponseDto> response) {
                if (response.isSuccessful() && response.body() != null) {
                    Route updatedRoute = convertDtoToRoute(response.body(), context);

                    // Busca as entregas reais no endpoint GET /api/deliveries/route/{routeId}
                    service.getDeliveriesByRouteId(numericId).enqueue(new Callback<List<DeliveryDto>>() {
                        @Override
                        public void onResponse(Call<List<DeliveryDto>> callDel, Response<List<DeliveryDto>> respDel) {
                            if (respDel.isSuccessful() && respDel.body() != null) {
                                List<Waypoint> realWaypoints = convertDeliveryDtosToWaypoints(respDel.body(), routeId, context);
                                updatedRoute.setWaypoints(realWaypoints);
                                recalculateAndPersistRouteEstimate(context, updatedRoute, null, null, () -> {
                                    if (callback != null) {
                                        mainHandler.post(() -> callback.onSuccess(updatedRoute));
                                    }
                                });
                            }
                            updateCacheRoute(routeId, updatedRoute);
                            if (callback != null) {
                                mainHandler.post(() -> callback.onSuccess(updatedRoute));
                            }
                        }

                        @Override
                        public void onFailure(Call<List<DeliveryDto>> callDel, Throwable t) {
                            updateCacheRoute(routeId, updatedRoute);
                            if (callback != null) {
                                mainHandler.post(() -> callback.onSuccess(updatedRoute));
                            }
                        }
                    });
                } else {
                    Route local = getRouteById(routeId);
                    if (local != null) {
                        if (callback != null) mainHandler.post(() -> callback.onSuccess(local));
                    } else {
                        if (callback != null) mainHandler.post(() -> callback.onError("Rota não encontrada na API (HTTP " + response.code() + ")"));
                    }
                }
            }

            @Override
            public void onFailure(Call<RouteResponseDto> call, Throwable t) {
                Route local = getRouteById(routeId);
                if (local != null) {
                    if (callback != null) mainHandler.post(() -> callback.onSuccess(local));
                } else {
                    if (callback != null) mainHandler.post(() -> callback.onError("Erro de conexão: " + t.getMessage()));
                }
            }
        });
    }

    /**
     * Atualiza o nome da rota localmente e sincroniza com PATCH /api/route/{id}.
     */
    public void updateRouteName(Context context, String routeId, String newName, RepositoryCallback<Route> callback) {
        Route route = getRouteById(routeId);
        String cleanName = (newName != null && !newName.trim().isEmpty()) ? newName.trim() : null;

        if (route != null) {
            route.setName(cleanName);
        }
        if (context != null) {
            RouteLocalStore.getInstance(context).saveRouteName(routeId, cleanName);
        }

        if (context == null) {
            if (callback != null) {
                if (route != null) callback.onSuccess(route);
                else callback.onError("Rota não encontrada");
            }
            return;
        }

        long numericId = parseNumericId(routeId);
        OrbiApiService service = ApiClient.getApiService(context);
        service.updateRoute(numericId, new RouteUpdateDto(cleanName != null ? cleanName : "")).enqueue(new Callback<RouteResponseDto>() {
            @Override
            public void onResponse(Call<RouteResponseDto> call, Response<RouteResponseDto> response) {
                if (response.isSuccessful() && response.body() != null) {
                    Route updated = convertDtoToRoute(response.body(), context);
                    updateCacheRoute(routeId, updated);
                    if (callback != null) {
                        mainHandler.post(() -> callback.onSuccess(updated));
                    }
                } else {
                    if (callback != null) {
                        if (route != null) mainHandler.post(() -> callback.onSuccess(route));
                        else mainHandler.post(() -> callback.onError("Não foi possível atualizar o nome da rota"));
                    }
                }
            }

            @Override
            public void onFailure(Call<RouteResponseDto> call, Throwable t) {
                if (callback != null) {
                    if (route != null) mainHandler.post(() -> callback.onSuccess(route));
                    else mainHandler.post(() -> callback.onError("Erro ao atualizar nome: " + t.getMessage()));
                }
            }
        });
    }

    private void updateCacheRoute(String routeId, Route updatedRoute) {
        boolean replaced = false;
        for (int i = 0; i < cachedRoutes.size(); i++) {
            if (cachedRoutes.get(i).getId().equals(routeId)) {
                cachedRoutes.set(i, updatedRoute);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            cachedRoutes.add(updatedRoute);
        }
    }

    /**
     * Consulta as paradas reais da rota diretamente via GET /api/deliveries/route/{routeId} da Orbi API.
     */
    public void fetchDeliveriesByRouteIdFromApi(Context context, String routeId, RepositoryCallback<List<Waypoint>> callback) {
        long numericId = parseNumericId(routeId);
        OrbiApiService service = ApiClient.getApiService(context);

        service.getDeliveriesByRouteId(numericId).enqueue(new Callback<List<DeliveryDto>>() {
            @Override
            public void onResponse(Call<List<DeliveryDto>> call, Response<List<DeliveryDto>> response) {
                if (response.isSuccessful() && response.body() != null) {
                    List<Waypoint> realWaypoints = convertDeliveryDtosToWaypoints(response.body(), routeId, context);

                    Route r = getRouteById(routeId);
                    if (r != null) {
                        // Preserva estados terminais já atualizados localmente
                        if (r.getWaypoints() != null) {
                            for (Waypoint realWp : realWaypoints) {
                                for (Waypoint localWp : r.getWaypoints()) {
                                    if (localWp.getDeliveryId() == realWp.getDeliveryId() && localWp.isTerminal()) {
                                        realWp.setStatus(localWp.getStatus());
                                        realWp.setCompletedAt(localWp.getCompletedAt());
                                        realWp.setJustification(localWp.getJustification());
                                    }
                                }
                            }
                        }
                        r.setWaypoints(realWaypoints);
                        recalculateAndPersistRouteEstimate(context, r, null, null, () -> {
                            if (callback != null) {
                                mainHandler.post(() -> callback.onSuccess(realWaypoints));
                            }
                        });
                    }

                    if (callback != null) {
                        mainHandler.post(() -> callback.onSuccess(realWaypoints));
                    }
                } else {
                    Route local = getRouteById(routeId);
                    if (local != null && local.getWaypoints() != null && !local.getWaypoints().isEmpty()) {
                        if (callback != null) mainHandler.post(() -> callback.onSuccess(local.getWaypoints()));
                    } else {
                        if (callback != null) mainHandler.post(() -> callback.onError("Nenhuma entrega encontrada para a rota (HTTP " + response.code() + ")"));
                    }
                }
            }

            @Override
            public void onFailure(Call<List<DeliveryDto>> call, Throwable t) {
                Route local = getRouteById(routeId);
                if (local != null && local.getWaypoints() != null && !local.getWaypoints().isEmpty()) {
                    if (callback != null) mainHandler.post(() -> callback.onSuccess(local.getWaypoints()));
                } else {
                    if (callback != null) mainHandler.post(() -> callback.onError("Erro de conexão ao buscar entregas: " + t.getMessage()));
                }
            }
        });
    }

    /**
     * Atualiza dinamicamente a estimativa de tempo da rota a partir de dados reais de paradas e/ou motor de rotas,
     * salvando o resultado na coluna de estimativa do armazenamento local do Orbi App.
     */
    public void recalculateAndPersistRouteEstimate(
            @Nullable Context context,
            @Nullable Route route,
            @Nullable Double driverLat,
            @Nullable Double driverLon,
            @Nullable Runnable onUpdated
    ) {
        if (route == null) return;

        // 1. Cálculo imediato baseado nas coordenadas reais das paradas pendentes
        int coordEstimateSeconds = route.calculateRealEstimateFromWaypointsSeconds(driverLat, driverLon);
        if (coordEstimateSeconds > 0 && route.getRemainingWaypoints() > 0) {
            route.setEstimatedDurationSeconds(coordEstimateSeconds);
            if (context != null) {
                RouteLocalStore.getInstance(context).saveEstimatedDurationSeconds(route.getId(), coordEstimateSeconds);
            }
        }

        // 2. Refinamento assíncrono com o motor de roteamento viário (OSRM / Orbi API Directions)
        if (context != null && route.getRemainingWaypoints() > 0) {
            refreshRealRouteEstimateFromRoutingEngine(context, route, driverLat, driverLon, onUpdated);
        } else if (onUpdated != null) {
            mainHandler.post(onUpdated);
        }
    }

    /**
     * Atualiza diretamente a estimativa dinâmica da rota (em segundos) a partir do cálculo em tempo real
     * da tela de navegação, persiste na coluna de estimativa no Orbi App e sincroniza com a Orbi API.
     */
    public void updateDynamicRouteEstimate(@Nullable Context context, String routeId, int estimatedDurationSeconds) {
        if (TextUtils.isEmpty(routeId) || estimatedDurationSeconds <= 0) return;
        Route route = getRouteById(routeId);
        if (route != null) {
            route.setEstimatedDurationSeconds(estimatedDurationSeconds);
        }
        if (context != null) {
            RouteLocalStore.getInstance(context).saveEstimatedDurationSeconds(routeId, estimatedDurationSeconds);
            long numericId = parseNumericId(routeId);
            ApiClient.getApiService(context)
                    .updateRoute(numericId, new RouteUpdateDto(estimatedDurationSeconds, null))
                    .enqueue(new Callback<RouteResponseDto>() {
                        @Override
                        public void onResponse(Call<RouteResponseDto> call, Response<RouteResponseDto> response) {
                        }

                        @Override
                        public void onFailure(Call<RouteResponseDto> call, Throwable t) {
                        }
                    });
        }
    }

    /**
     * Contabiliza o tempo real de uso da parte de navegação do app para a rota especificada.
     */
    public long addNavigationElapsedMillis(@Nullable Context context, String routeId, long deltaMillis) {
        if (TextUtils.isEmpty(routeId) || deltaMillis <= 0L) return 0L;
        Route route = getRouteById(routeId);
        long updatedMillis = 0L;

        if (context != null) {
            updatedMillis = RouteLocalStore.getInstance(context).addNavigationElapsedMillis(routeId, deltaMillis);
        }
        if (route != null) {
            if (context != null) {
                route.setNavigationElapsedMillis(updatedMillis);
            } else {
                updatedMillis = route.addNavigationElapsedMillis(deltaMillis);
            }
        }
        return updatedMillis;
    }

    private void refreshRealRouteEstimateFromRoutingEngine(
            @NonNull Context context,
            @NonNull Route route,
            @Nullable Double driverLat,
            @Nullable Double driverLon,
            @Nullable Runnable onUpdated
    ) {
        List<Waypoint> pending = new ArrayList<>();
        if (route.getWaypoints() != null) {
            for (Waypoint w : route.getWaypoints()) {
                if (!w.isTerminal() && (Math.abs(w.getLatitude()) > 0.0001 || Math.abs(w.getLongitude()) > 0.0001)) {
                    pending.add(w);
                }
            }
        }

        if (pending.isEmpty()) {
            if (onUpdated != null) mainHandler.post(onUpdated);
            return;
        }

        StringBuilder coordsBuilder = new StringBuilder();
        int pointCount = 0;

        if (driverLat != null && driverLon != null && (Math.abs(driverLat) > 0.0001 || Math.abs(driverLon) > 0.0001)) {
            coordsBuilder.append(String.format(Locale.US, "%f,%f", driverLon, driverLat));
            pointCount++;
        }

        for (Waypoint wp : pending) {
            if (pointCount > 0) coordsBuilder.append(";");
            coordsBuilder.append(String.format(Locale.US, "%f,%f", wp.getLongitude(), wp.getLatitude()));
            pointCount++;
        }

        // Se só há 1 ponto pendente e ainda não temos posição GPS do motorista, consulta direções da rota na Orbi API
        if (pointCount < 2) {
            fetchRouteDirections(context, route.getId(), new RepositoryCallback<DirectionsResponseDto>() {
                @Override
                public void onSuccess(DirectionsResponseDto result) {
                    if (result != null && result.getDurationSeconds() > 0) {
                        int totalStops = Math.max(1, route.getTotalWaypoints());
                        int remainingStops = Math.max(1, route.getRemainingWaypoints());
                        double ratio = (double) remainingStops / totalStops;
                        int scaledSeconds = Math.max(60, (int) Math.round(result.getDurationSeconds() * ratio));
                        updateDynamicRouteEstimate(context, route.getId(), scaledSeconds);
                        if (onUpdated != null) mainHandler.post(onUpdated);
                    }
                }

                @Override
                public void onError(String message) {
                    if (onUpdated != null) mainHandler.post(onUpdated);
                }
            });
            return;
        }

        final int pendingStopsCount = pending.size();
        String url = "https://router.project-osrm.org/route/v1/driving/" + coordsBuilder + "?overview=false";
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "OrbiApp-Android/1.0")
                .build();

        routingHttpClient.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(@NonNull okhttp3.Call call, @NonNull IOException e) {
                if (onUpdated != null) mainHandler.post(onUpdated);
            }

            @Override
            public void onResponse(@NonNull okhttp3.Call call, @NonNull okhttp3.Response response) throws IOException {
                if (response.isSuccessful() && response.body() != null) {
                    try {
                        String bodyStr = response.body().string();
                        JSONObject json = new JSONObject(bodyStr);
                        JSONArray routes = json.optJSONArray("routes");
                        if (routes != null && routes.length() > 0) {
                            double durationSec = routes.getJSONObject(0).optDouble("duration", 0.0);
                            if (durationSec > 0.0) {
                                int totalEstimateSec = Math.max(60, (int) Math.round(durationSec + (pendingStopsCount * 60.0)));
                                updateDynamicRouteEstimate(context, route.getId(), totalEstimateSec);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
                if (onUpdated != null) mainHandler.post(onUpdated);
            }
        });
    }

    public List<Waypoint> convertDeliveryDtosToWaypoints(List<DeliveryDto> dtos, String routeId, Context context) {
        List<Waypoint> waypoints = new ArrayList<>();
        if (dtos == null) return waypoints;

        for (DeliveryDto d : dtos) {
            WaypointStatus ws = mapOrbiDeliveryStatus(d.getStatus());
            long deliveryId = d.getId() != null ? d.getId() : (long) d.getOrder();
            int order = d.getOrder() != null ? d.getOrder() : 1;
            String address = !TextUtils.isEmpty(d.getAddress()) ? d.getAddress() : "Endereço não informado";

            double lat = (d.getLatitude() != null && Math.abs(d.getLatitude()) > 0.0001) ? d.getLatitude() : -23.550520;
            double lon = (d.getLongitude() != null && Math.abs(d.getLongitude()) > 0.0001) ? d.getLongitude() : -46.633308;

            Waypoint wp = new Waypoint(
                    deliveryId,
                    routeId,
                    order,
                    address,
                    lat,
                    lon,
                    ws
            );

            if (!TextUtils.isEmpty(d.getRecipientEmail())) {
                wp.setRecipientName(d.getRecipientEmail());
            } else {
                wp.setRecipientName("Parada " + order);
            }

            if (!TextUtils.isEmpty(d.getDetails())) {
                wp.setJustification(d.getDetails());
            }

            // Se veio sem coordenadas reais e possui endereço textual, refina com geocoder em background
            boolean hasCoordinates = d.getLatitude() != null && d.getLongitude() != null
                    && (Math.abs(d.getLatitude()) > 0.0001 || Math.abs(d.getLongitude()) > 0.0001);

            if (!hasCoordinates && context != null && !TextUtils.isEmpty(d.getAddress())) {
                AddressGeocoder.geocodeAddress(context, d.getAddress(), new AddressGeocoder.GeocodeCallback() {
                    @Override
                    public void onGeocoded(double latitude, double longitude) {
                        wp.setLatitude(latitude);
                        wp.setLongitude(longitude);
                        Route parentRoute = getRouteById(routeId);
                        if (parentRoute != null) {
                            recalculateAndPersistRouteEstimate(context, parentRoute, null, null, null);
                        }
                    }

                    @Override
                    public void onError(String error) {
                    }
                });
            }

            waypoints.add(wp);
        }
        return waypoints;
    }

    /**
     * Avança o status da entrega via PATCH /api/deliveries/{id}/next-status da Orbi API.
     * Segue o ciclo da Orbi API: AT_PICKUP -> IN_TRANSIT -> DELIVERED.
     */
    public void advanceDelivery(Context context, String routeId, long deliveryId, RepositoryCallback<Boolean> callback) {
        Route route = getRouteById(routeId);
        Waypoint target = null;
        if (route != null) {
            for (Waypoint w : route.getWaypoints()) {
                if (w.getDeliveryId() == deliveryId) {
                    target = w;
                    break;
                }
            }
        }

        final Waypoint finalTarget = target;
        if (finalTarget != null) {
            // Transição conforme a máquina de estados oficial da Orbi API
            if (finalTarget.isAtPickup()) {
                finalTarget.setStatus(WaypointStatus.IN_TRANSIT);
            } else if (finalTarget.isInTransit()) {
                finalTarget.setStatus(WaypointStatus.DELIVERED);
                finalTarget.setCompletedAt(System.currentTimeMillis());
            } else {
                finalTarget.setStatus(WaypointStatus.DELIVERED);
                finalTarget.setCompletedAt(System.currentTimeMillis());
            }

            // Se todas as paradas foram tratadas, marca a rota como concluída e registra tempo imutável
            if (route != null) {
                if (route.areAllWaypointsHandled()) {
                    finalizeRouteCompletion(context, route);
                } else {
                    recalculateAndPersistRouteEstimate(context, route, null, null, null);
                }
            }

            OrbiApiService service = ApiClient.getApiService(context);
            service.advanceDeliveryStatus(deliveryId).enqueue(new Callback<Void>() {
                @Override
                public void onResponse(Call<Void> call, Response<Void> response) {
                    mainHandler.post(() -> callback.onSuccess(true));
                }

                @Override
                public void onFailure(Call<Void> call, Throwable t) {
                    mainHandler.post(() -> callback.onSuccess(true)); // mantém atualização local
                }
            });
        } else {
            callback.onError("Parada não encontrada");
        }
    }

    /**
     * Conclui a entrega via PATCH /api/deliveries/{id}/delivered da Orbi API.
     * Caso o ID local esteja dessincronizado (404 "Entrega não encontrada"), resolve o ID real
     * via GET /api/deliveries/route/{routeId} e reexecuta a transição na API.
     */
    public void completeDelivery(Context context, String routeId, long deliveryId, RepositoryCallback<Boolean> callback) {
        Route route = getRouteById(routeId);
        Waypoint target = findTargetWaypoint(route, deliveryId);

        final Waypoint finalTarget = target;
        if (finalTarget != null) {
            OrbiApiService service = ApiClient.getApiService(context);
            executeCompleteDeliveryCall(context, service, routeId, route, finalTarget, finalTarget.getDeliveryId(), true, callback);
        } else {
            callback.onError("Parada não encontrada");
        }
    }

    private void executeCompleteDeliveryCall(
            Context context,
            OrbiApiService service,
            String routeId,
            Route route,
            Waypoint finalTarget,
            long targetDeliveryId,
            boolean allowResolveRetry,
            RepositoryCallback<Boolean> callback
    ) {
        service.completeDelivery(targetDeliveryId).enqueue(new Callback<Void>() {
            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {
                if (response.isSuccessful()) {
                    markWaypointDeliveredLocally(context, route, finalTarget);
                    mainHandler.post(() -> callback.onSuccess(true));
                } else if (allowResolveRetry && (response.code() == 404 || response.code() == 400)) {
                    resolveRealDeliveryIdFromRoute(context, service, routeId, route, finalTarget, resolvedId -> {
                        if (resolvedId > 0 && resolvedId != targetDeliveryId) {
                            executeCompleteDeliveryCall(context, service, routeId, route, finalTarget, resolvedId, false, callback);
                        } else {
                            long idToUse = resolvedId > 0 ? resolvedId : targetDeliveryId;
                            advanceToDeliveredViaNextStatus(context, service, route, finalTarget, idToUse, 3, callback);
                        }
                    });
                } else if (response.code() == 404 || response.code() == 405 || response.code() == 400) {
                    advanceToDeliveredViaNextStatus(context, service, route, finalTarget, targetDeliveryId, 3, callback);
                } else {
                    String errorMsg = "Erro na API: HTTP " + response.code();
                    try {
                        if (response.errorBody() != null) {
                            String bodyStr = response.errorBody().string();
                            if (!bodyStr.isEmpty()) errorMsg += " (" + bodyStr + ")";
                        }
                    } catch (Exception ignored) {}
                    final String finalMsg = errorMsg;
                    mainHandler.post(() -> callback.onError(finalMsg));
                }
            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {
                markWaypointDeliveredLocally(context, route, finalTarget);
                mainHandler.post(() -> callback.onSuccess(true));
            }
        });
    }

    private void markWaypointDeliveredLocally(Context context, Route route, Waypoint waypoint) {
        waypoint.setStatus(WaypointStatus.DELIVERED);
        waypoint.setCompletedAt(System.currentTimeMillis());
        if (route != null) {
            if (waypoint.isPickupPoint()) {
                route.setStatus(RouteStatus.IN_PROGRESS);
            }
            if (!waypoint.isPickupPoint() && route.areAllWaypointsHandled()) {
                finalizeRouteCompletion(context, route);
            } else {
                recalculateAndPersistRouteEstimate(context, route, null, null, null);
            }
        }
    }

    private void advanceToDeliveredViaNextStatus(
            Context context,
            OrbiApiService service,
            Route route,
            Waypoint finalTarget,
            long deliveryId,
            int remainingSteps,
            RepositoryCallback<Boolean> callback
    ) {
        service.advanceDeliveryStatus(deliveryId).enqueue(new Callback<Void>() {
            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {
                if (response.isSuccessful() && remainingSteps > 1) {
                    advanceToDeliveredViaNextStatus(context, service, route, finalTarget, deliveryId, remainingSteps - 1, callback);
                } else {
                    markWaypointDeliveredLocally(context, route, finalTarget);
                    mainHandler.post(() -> callback.onSuccess(true));
                }
            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {
                markWaypointDeliveredLocally(context, route, finalTarget);
                mainHandler.post(() -> callback.onSuccess(true));
            }
        });
    }

    /**
     * Cancela a entrega via PATCH /api/deliveries/{id}/cancel da Orbi API com registro de justificativa.
     */
    public void cancelDelivery(Context context, String routeId, long deliveryId, String justification, RepositoryCallback<Boolean> callback) {
        Route route = getRouteById(routeId);
        Waypoint target = findTargetWaypoint(route, deliveryId);

        final Waypoint finalTarget = target;
        if (finalTarget != null) {
            finalTarget.setStatus(WaypointStatus.CANCELLED);
            finalTarget.setJustification(justification);

            if (route != null) {
                if (route.areAllWaypointsHandled()) {
                    finalizeRouteCompletion(context, route);
                } else {
                    recalculateAndPersistRouteEstimate(context, route, null, null, null);
                }
            }

            OrbiApiService service = ApiClient.getApiService(context);
            DeliveryDetailsDto body = new DeliveryDetailsDto(justification);
            executeCancelDeliveryCall(context, service, routeId, route, finalTarget, finalTarget.getDeliveryId(), body, true, callback);
        } else {
            callback.onError("Parada não encontrada");
        }
    }

    private void executeCancelDeliveryCall(
            Context context,
            OrbiApiService service,
            String routeId,
            Route route,
            Waypoint finalTarget,
            long targetDeliveryId,
            DeliveryDetailsDto body,
            boolean allowResolveRetry,
            RepositoryCallback<Boolean> callback
    ) {
        service.cancelDelivery(targetDeliveryId, body).enqueue(new Callback<Void>() {
            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {
                if (response.isSuccessful()) {
                    mainHandler.post(() -> callback.onSuccess(true));
                } else if (allowResolveRetry && (response.code() == 404 || response.code() == 400)) {
                    resolveRealDeliveryIdFromRoute(context, service, routeId, route, finalTarget, resolvedId -> {
                        if (resolvedId > 0 && resolvedId != targetDeliveryId) {
                            executeCancelDeliveryCall(context, service, routeId, route, finalTarget, resolvedId, body, false, callback);
                        } else {
                            mainHandler.post(() -> callback.onSuccess(true));
                        }
                    });
                } else if (response.code() == 404 || response.code() == 400) {
                    mainHandler.post(() -> callback.onSuccess(true));
                } else {
                    String errorMsg = "Erro na API: HTTP " + response.code();
                    try {
                        if (response.errorBody() != null) {
                            String bodyStr = response.errorBody().string();
                            if (!bodyStr.isEmpty()) errorMsg += " (" + bodyStr + ")";
                        }
                    } catch (Exception ignored) {}
                    final String finalMsg = errorMsg;
                    mainHandler.post(() -> callback.onError(finalMsg));
                }
            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {
                mainHandler.post(() -> callback.onSuccess(true));
            }
        });
    }

    /**
     * Pula a entrega via PATCH /api/deliveries/{id}/skip da Orbi API com registro de justificativa nos details.
     */
    public void skipDelivery(Context context, String routeId, long deliveryId, String justification, RepositoryCallback<Boolean> callback) {
        Route route = getRouteById(routeId);
        Waypoint target = findTargetWaypoint(route, deliveryId);

        final Waypoint finalTarget = target;
        if (finalTarget != null) {
            finalTarget.setStatus(WaypointStatus.SKIPPED);
            finalTarget.setJustification(justification);

            if (route != null) {
                // Move a parada pulada para a última posição da fila de endereços (antes do ponto de retorno C)
                route.postponeWaypoint(finalTarget.getDeliveryId());

                if (route.areAllWaypointsHandled()) {
                    finalizeRouteCompletion(context, route);
                } else {
                    recalculateAndPersistRouteEstimate(context, route, null, null, null);
                }
            }

            OrbiApiService service = ApiClient.getApiService(context);
            DeliveryDetailsDto body = new DeliveryDetailsDto(justification);
            executeSkipDeliveryCall(context, service, routeId, route, finalTarget, finalTarget.getDeliveryId(), body, true, callback);
        } else {
            callback.onError("Parada não encontrada");
        }
    }

    private void executeSkipDeliveryCall(
            Context context,
            OrbiApiService service,
            String routeId,
            Route route,
            Waypoint finalTarget,
            long targetDeliveryId,
            DeliveryDetailsDto body,
            boolean allowResolveRetry,
            RepositoryCallback<Boolean> callback
    ) {
        service.skipDelivery(targetDeliveryId, body).enqueue(new Callback<Void>() {
            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {
                if (response.isSuccessful()) {
                    mainHandler.post(() -> callback.onSuccess(true));
                } else if (allowResolveRetry && (response.code() == 404 || response.code() == 400 || response.code() >= 500)) {
                    resolveRealDeliveryIdFromRoute(context, service, routeId, route, finalTarget, resolvedId -> {
                        if (resolvedId > 0 && resolvedId != targetDeliveryId) {
                            executeSkipDeliveryCall(context, service, routeId, route, finalTarget, resolvedId, body, false, callback);
                        } else {
                            // Mantém o pulo aplicado localmente caso o banco remoto retorne 500 (ex: ENUM desatualizado)
                            mainHandler.post(() -> callback.onSuccess(true));
                        }
                    });
                } else {
                    // Resiliência offline-first: preserva o status SKIPPED local para não travar a navegação do motorista
                    mainHandler.post(() -> callback.onSuccess(true));
                }
            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {
                mainHandler.post(() -> callback.onSuccess(true));
            }
        });
    }

    private interface DeliveryIdResolverCallback {
        void onResolved(long realDeliveryId);
    }

    private Waypoint findTargetWaypoint(Route route, long deliveryId) {
        if (route == null || route.getWaypoints() == null) return null;
        for (Waypoint w : route.getWaypoints()) {
            if (w.getDeliveryId() == deliveryId) {
                return w;
            }
        }
        return route.getNextPendingWaypoint();
    }

    /**
     * Consulta GET /api/deliveries/route/{routeId} para sincronizar os IDs reais do banco de dados
     * quando uma chamada PATCH retorna 404 por dessincronização de IDs locais.
     */
    private void resolveRealDeliveryIdFromRoute(
            Context context,
            OrbiApiService service,
            String routeId,
            Route route,
            Waypoint targetWaypoint,
            DeliveryIdResolverCallback resolverCallback
    ) {
        long numericRouteId = parseNumericId(routeId);
        service.getDeliveriesByRouteId(numericRouteId).enqueue(new Callback<List<DeliveryDto>>() {
            @Override
            public void onResponse(Call<List<DeliveryDto>> call, Response<List<DeliveryDto>> response) {
                if (response.isSuccessful() && response.body() != null && !response.body().isEmpty()) {
                    long resolved = matchAndSyncDeliveryIds(response.body(), route, targetWaypoint);
                    resolverCallback.onResolved(resolved);
                } else {
                    service.getRouteDeliveries(numericRouteId).enqueue(new Callback<List<DeliveryDto>>() {
                        @Override
                        public void onResponse(Call<List<DeliveryDto>> call2, Response<List<DeliveryDto>> resp2) {
                            if (resp2.isSuccessful() && resp2.body() != null && !resp2.body().isEmpty()) {
                                long resolved = matchAndSyncDeliveryIds(resp2.body(), route, targetWaypoint);
                                resolverCallback.onResolved(resolved);
                            } else {
                                resolverCallback.onResolved(-1L);
                            }
                        }

                        @Override
                        public void onFailure(Call<List<DeliveryDto>> call2, Throwable t) {
                            resolverCallback.onResolved(-1L);
                        }
                    });
                }
            }

            @Override
            public void onFailure(Call<List<DeliveryDto>> call, Throwable t) {
                resolverCallback.onResolved(-1L);
            }
        });
    }

    private long matchAndSyncDeliveryIds(List<DeliveryDto> dtos, Route route, Waypoint targetWaypoint) {
        if (dtos == null || dtos.isEmpty()) return -1L;

        // Sincroniza todos os deliveryIds das paradas da rota pela ordem (order)
        if (route != null && route.getWaypoints() != null) {
            for (Waypoint wp : route.getWaypoints()) {
                for (DeliveryDto d : dtos) {
                    if (d.getId() != null && d.getOrder() != null && d.getOrder() == wp.getSequenceOrder()) {
                        wp.setDeliveryId(d.getId());
                        break;
                    }
                }
            }
        }

        if (targetWaypoint != null) {
            // 1. Busca pela ordem exata da parada na rota
            for (DeliveryDto d : dtos) {
                if (d.getId() != null && d.getOrder() != null && d.getOrder() == targetWaypoint.getSequenceOrder()) {
                    targetWaypoint.setDeliveryId(d.getId());
                    return d.getId();
                }
            }
            // 2. Busca pelo endereço correspondente
            String targetAddr = targetWaypoint.getFullAddress() != null ? targetWaypoint.getFullAddress().trim() : "";
            for (DeliveryDto d : dtos) {
                if (d.getId() != null && d.getAddress() != null && d.getAddress().trim().equalsIgnoreCase(targetAddr)) {
                    targetWaypoint.setDeliveryId(d.getId());
                    return d.getId();
                }
            }
            // 3. Fallback: primeira entrega pendente da rota no servidor
            for (DeliveryDto d : dtos) {
                WaypointStatus ws = mapOrbiDeliveryStatus(d.getStatus());
                if (d.getId() != null && !ws.isTerminal()) {
                    targetWaypoint.setDeliveryId(d.getId());
                    return d.getId();
                }
            }
        }
        return -1L;
    }

    /**
     * Pula a parada enviando o endereço para o final da fila de pendentes da rota.
     */
    public void postponeDelivery(Context context, String routeId, long deliveryId, RepositoryCallback<Boolean> callback) {
        Route route = getRouteById(routeId);
        if (route != null) {
            boolean postponed = route.postponeWaypoint(deliveryId);
            if (postponed) {
                recalculateAndPersistRouteEstimate(context, route, null, null, null);
                mainHandler.post(() -> callback.onSuccess(true));
                return;
            }
        }
        mainHandler.post(() -> callback.onError("Parada não encontrada"));
    }

    /**
     * Mantém compatibilidade com chamadas anteriores de Skip redirecionando para o adiamento da fila.
     */
    public void skipWaypoint(Context context, String routeId, long deliveryId, String justification, RepositoryCallback<Boolean> callback) {
        postponeDelivery(context, routeId, deliveryId, callback);
    }

    /**
     * Obtém direções e traçado GeoJSON via GET /api/route/{id}/directions da Orbi API.
     */
    public void fetchRouteDirections(Context context, String routeId, RepositoryCallback<DirectionsResponseDto> callback) {
        long numericId = parseNumericId(routeId);
        OrbiApiService service = ApiClient.getApiService(context);

        service.getRouteDirections(numericId).enqueue(new Callback<DirectionsResponseDto>() {
            @Override
            public void onResponse(Call<DirectionsResponseDto> call, Response<DirectionsResponseDto> response) {
                if (response.isSuccessful() && response.body() != null) {
                    DirectionsResponseDto body = response.body();
                    if (body.getDurationSeconds() > 0) {
                        Route r = getRouteById(routeId);
                        int totalStops = (r != null && r.getTotalWaypoints() > 0) ? r.getTotalWaypoints() : 1;
                        int remainingStops = (r != null && r.getRemainingWaypoints() > 0) ? r.getRemainingWaypoints() : totalStops;
                        int estSec = Math.max(60, (int) Math.round(body.getDurationSeconds() * ((double) remainingStops / totalStops)));
                        updateDynamicRouteEstimate(context, routeId, estSec);
                    }
                    mainHandler.post(() -> callback.onSuccess(body));
                } else {
                    mainHandler.post(() -> callback.onError("Erro na consulta de direções: HTTP " + response.code()));
                }
            }

            @Override
            public void onFailure(Call<DirectionsResponseDto> call, Throwable t) {
                mainHandler.post(() -> callback.onError("Falha ao buscar direções: " + t.getMessage()));
            }
        });
    }

    private Route convertDtoToRoute(RouteResponseDto dto, Context context) {
        String routeIdStr = String.valueOf(dto.getId());
        Route existingRoute = getRouteById(routeIdStr);
        RouteLocalStore.RouteMetricsRecord localMetrics = context != null
                ? RouteLocalStore.getInstance(context).getMetrics(routeIdStr)
                : null;

        List<Waypoint> waypoints = new ArrayList<>();
        if (dto.getDeliveries() != null && !dto.getDeliveries().isEmpty()) {
            waypoints.addAll(convertDeliveryDtosToWaypoints(dto.getDeliveries(), routeIdStr, context));
        } else if (existingRoute != null && existingRoute.getWaypoints() != null && !existingRoute.getWaypoints().isEmpty()) {
            // Preserva paradas já obtidas anteriormente da API
            waypoints.addAll(existingRoute.getWaypoints());
        }

        RouteStatus rs = mapOrbiRouteStatus(dto.getStatus());

        // 1. Resolução do Nome da Rota (API -> Cache Local / SQLite -> Fallback código padrão)
        String routeName = null;
        if (dto.getName() != null && !dto.getName().trim().isEmpty()) {
            routeName = dto.getName().trim();
            if (context != null) {
                RouteLocalStore.getInstance(context).saveRouteName(routeIdStr, routeName);
            }
        } else if (localMetrics != null && !TextUtils.isEmpty(localMetrics.routeName)) {
            routeName = localMetrics.routeName;
        } else if (existingRoute != null && existingRoute.hasCustomName()) {
            routeName = existingRoute.getName();
        }

        String routeCode = !TextUtils.isEmpty(routeName)
                ? routeName
                : "ROTA-ORBI-" + dto.getId();

        // 2. Resolução da Estimativa Real Dinâmica (em segundos/minutos)
        // Prioridade máxima: valor oficial calculado e salvo no banco de dados da API
        int estimatedSeconds = 0;
        if (dto.getEstimatedDurationSeconds() != null && dto.getEstimatedDurationSeconds() > 0) {
            estimatedSeconds = dto.getEstimatedDurationSeconds();
        } else if (localMetrics != null && localMetrics.estimatedDurationSeconds != null && localMetrics.estimatedDurationSeconds > 0) {
            estimatedSeconds = localMetrics.estimatedDurationSeconds;
        } else if (existingRoute != null && existingRoute.getEstimatedDurationSeconds() > 0) {
            estimatedSeconds = existingRoute.getEstimatedDurationSeconds();
        } else if (dto.getTotalDistance() > 0.0) {
            // totalDistance da API (em metros ou km): se > 200 assume metros, caso contrário km
            double meters = dto.getTotalDistance() > 200.0 ? dto.getTotalDistance() : (dto.getTotalDistance() * 1000.0);
            estimatedSeconds = Math.max(60, (int) Math.round(meters / 8.33));
        }

        int initialMinutes = estimatedSeconds > 0
                ? Math.max(1, (int) Math.round(estimatedSeconds / 60.0))
                : (dto.getTotalStops() != null && dto.getTotalStops() > 0 ? dto.getTotalStops() * 6 : 15);

        Route route = new Route(
                routeIdStr,
                routeCode,
                routeName,
                dto.getDriverInfo() != null ? dto.getDriverInfo().getUserId() : "",
                rs,
                initialMinutes,
                waypoints
        );

        if (estimatedSeconds > 0) {
            route.setEstimatedDurationSeconds(estimatedSeconds);
        } else if (!waypoints.isEmpty()) {
            int realSec = route.calculateRealEstimateFromWaypointsSeconds(null, null);
            route.setEstimatedDurationSeconds(realSec);
            if (context != null) {
                RouteLocalStore.getInstance(context).saveEstimatedDurationSeconds(routeIdStr, realSec);
            }
        }

        // 3. Restaura o tempo acumulado de navegação e a coluna imutável de tempo de conclusão
        long navMillis = 0L;
        if (localMetrics != null) {
            navMillis = localMetrics.navigationElapsedMillis;
        } else if (existingRoute != null) {
            navMillis = existingRoute.getNavigationElapsedMillis();
        }
        route.setNavigationElapsedMillis(navMillis);

        Long completedSec = null;
        if (localMetrics != null && localMetrics.completedDurationSeconds != null) {
            completedSec = localMetrics.completedDurationSeconds;
        } else if (existingRoute != null && existingRoute.getCompletedDurationSeconds() != null) {
            completedSec = existingRoute.getCompletedDurationSeconds();
        } else if (dto.getCompletedDurationSeconds() != null) {
            completedSec = dto.getCompletedDurationSeconds();
        }

        if (completedSec != null) {
            route.recordCompletedDuration(completedSec);
        } else if (rs == RouteStatus.COMPLETED) {
            long finalSeconds = route.getNavigationElapsedSeconds();
            route.recordCompletedDuration(finalSeconds);
            if (context != null) {
                RouteLocalStore.getInstance(context).recordCompletedDurationSeconds(routeIdStr, finalSeconds);
            }
        }

        return route;
    }

    /**
     * Retorna a próxima rota ativa da lista (ignorando rotas com status COMPLETED ou CANCELLED).
     */
    public Route getNextActiveRoute(String currentRouteId) {
        int currentIndex = -1;
        for (int i = 0; i < cachedRoutes.size(); i++) {
            if (cachedRoutes.get(i).getId().equals(currentRouteId)) {
                currentIndex = i;
                break;
            }
        }

        // 1. Procura a partir da posição da rota atual para frente
        for (int i = currentIndex + 1; i < cachedRoutes.size(); i++) {
            Route r = cachedRoutes.get(i);
            if (!r.getStatus().isTerminal() && !r.areAllWaypointsHandled()) {
                return r;
            }
        }

        // 2. Se não encontrou depois, busca a partir do início
        for (int i = 0; i <= currentIndex && i < cachedRoutes.size(); i++) {
            Route r = cachedRoutes.get(i);
            if (!r.getStatus().isTerminal() && !r.areAllWaypointsHandled() && !r.getId().equals(currentRouteId)) {
                return r;
            }
        }

        return null;
    }

    public List<Route> getRoutes(RouteStatus filter) {
        List<Route> result = new ArrayList<>();
        for (Route r : cachedRoutes) {
            if (filter == RouteStatus.COMPLETED) {
                if (r.getStatus() == RouteStatus.COMPLETED) {
                    result.add(r);
                }
            } else if (filter == RouteStatus.CANCELLED) {
                if (r.getStatus() == RouteStatus.CANCELLED) {
                    result.add(r);
                }
            } else if (filter == RouteStatus.ASSIGNED) {
                if (r.getStatus() == RouteStatus.ASSIGNED || r.getStatus() == RouteStatus.PENDING) {
                    result.add(r);
                }
            } else if (filter == RouteStatus.ALL) {
                // Em "Todas", rotas finalizadas (COMPLETED ou CANCELLED) ficam ocultas por padrão
                if (!r.getStatus().isTerminal()) {
                    result.add(r);
                }
            } else {
                if (r.getStatus() == filter) {
                    result.add(r);
                }
            }
        }
        return result;
    }

    public Route getRouteById(String id) {
        for (Route r : cachedRoutes) {
            if (r.getId().equals(id)) {
                return r;
            }
        }
        return null;
    }

    public boolean startRoute(String routeId) {
        return startRoute(null, routeId);
    }

    public boolean startRoute(Context context, String routeId) {
        Route route = getRouteById(routeId);
        if (route != null) {
            boolean wasAssigned = route.getStatus() == RouteStatus.ASSIGNED || route.getStatus() == RouteStatus.PENDING;
            route.setStatus(RouteStatus.IN_PROGRESS);
            if (context != null && wasAssigned) {
                long numericId = parseNumericId(routeId);
                ApiClient.getApiService(context).advanceRouteStatus(numericId).enqueue(new Callback<Void>() {
                    @Override
                    public void onResponse(Call<Void> call, Response<Void> response) {
                    }

                    @Override
                    public void onFailure(Call<Void> call, Throwable t) {
                    }
                });
            }
            return true;
        }
        return false;
    }

    public boolean completeRoute(String routeId) {
        return completeRoute(null, routeId);
    }

    public boolean completeRoute(Context context, String routeId) {
        Route route = getRouteById(routeId);
        if (route != null) {
            finalizeRouteCompletion(context, route);
            return true;
        }
        return false;
    }

    /**
     * Finaliza a rota marcando-a como COMPLETED, registrando o tempo contabilizado durante a navegação
     * na coluna separada e imutável {@code completed_duration_seconds}, e sincronizando com a Orbi API.
     */
    private void finalizeRouteCompletion(@Nullable Context context, @NonNull Route route) {
        boolean wasNotCompleted = route.getStatus() != RouteStatus.COMPLETED;
        route.setStatus(RouteStatus.COMPLETED);

        if (context != null) {
            RouteLocalStore store = RouteLocalStore.getInstance(context);
            RouteLocalStore.RouteMetricsRecord rec = store.getMetrics(route.getId());
            if (rec != null && rec.navigationElapsedMillis > route.getNavigationElapsedMillis()) {
                route.setNavigationElapsedMillis(rec.navigationElapsedMillis);
            }
            long elapsedSeconds = route.getNavigationElapsedSeconds();
            route.recordCompletedDuration(elapsedSeconds);
            store.recordCompletedDurationSeconds(route.getId(), elapsedSeconds);
        } else {
            route.recordCompletedDurationFromNavigation();
        }

        if (context != null) {
            long numericId = parseNumericId(route.getId());
            Integer estSec = route.getEstimatedDurationSeconds() > 0 ? route.getEstimatedDurationSeconds() : null;
            Long compSec = route.getCompletedDurationSeconds();
            ApiClient.getApiService(context)
                    .updateRoute(numericId, new RouteUpdateDto(estSec, compSec))
                    .enqueue(new Callback<RouteResponseDto>() {
                        @Override
                        public void onResponse(Call<RouteResponseDto> call, Response<RouteResponseDto> response) {
                        }

                        @Override
                        public void onFailure(Call<RouteResponseDto> call, Throwable t) {
                        }
                    });

            if (wasNotCompleted) {
                ApiClient.getApiService(context).advanceRouteStatus(numericId).enqueue(new Callback<Void>() {
                    @Override
                    public void onResponse(Call<Void> call, Response<Void> response) {
                    }

                    @Override
                    public void onFailure(Call<Void> call, Throwable t) {
                    }
                });
            }
        }
    }

    private long parseNumericId(String id) {
        try {
            return Long.parseLong(id.replaceAll("\\D+", ""));
        } catch (Exception e) {
            return 1L;
        }
    }

    private WaypointStatus mapOrbiDeliveryStatus(String status) {
        if (status == null) return WaypointStatus.AT_PICKUP;
        switch (status.toUpperCase()) {
            case "DELIVERED":
            case "COMPLETED":
                return WaypointStatus.DELIVERED;
            case "CANCELLED":
                return WaypointStatus.CANCELLED;
            case "SKIPPED":
                return WaypointStatus.SKIPPED;
            case "IN_TRANSIT":
            case "OUT_FOR_DELIVERY":
                return WaypointStatus.IN_TRANSIT;
            case "TO_BE_DELIVERED":
            case "AT_PICKUP":
            case "REQUESTED":
            case "ACCEPTED":
            default:
                return WaypointStatus.AT_PICKUP;
        }
    }

    private RouteStatus mapOrbiRouteStatus(String status) {
        if (status == null) return RouteStatus.ASSIGNED;
        switch (status.toUpperCase()) {
            case "IN_PROGRESS":
                return RouteStatus.IN_PROGRESS;
            case "COMPLETED":
                return RouteStatus.COMPLETED;
            case "CANCELLED":
                return RouteStatus.CANCELLED;
            case "PENDING":
                return RouteStatus.PENDING;
            case "CREATED":
            case "ASSIGNED":
            default:
                return RouteStatus.ASSIGNED;
        }
    }
}
