package com.orbi.orbi_app.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class Route implements Serializable {
    private String id;
    private String code;
    private String name;
    private String driverId;
    private RouteStatus status;
    private int estimatedDurationMinutes;
    private int estimatedDurationSeconds;
    private long navigationElapsedMillis;
    private Long completedDurationSeconds;
    private List<Waypoint> waypoints;

    public Route(String id, String code, String driverId, RouteStatus status,
                 int estimatedDurationMinutes, List<Waypoint> waypoints) {
        this(id, code, resolveInitialName(id, code), driverId, status, estimatedDurationMinutes, waypoints);
    }

    public Route(String id, String code, String name, String driverId, RouteStatus status,
                 int estimatedDurationMinutes, List<Waypoint> waypoints) {
        this.id = id;
        this.name = (name != null && !name.trim().isEmpty()) ? name.trim() : null;
        if (this.name != null) {
            this.code = this.name;
        } else if (code != null && !code.trim().isEmpty()) {
            this.code = code.trim();
        } else {
            this.code = "ROTA-ORBI-" + id;
        }
        this.driverId = driverId;
        this.status = status != null ? status : RouteStatus.ASSIGNED;
        this.waypoints = waypoints != null ? waypoints : new ArrayList<>();
        assignEndpointRoles();
        int safeMinutes = Math.max(1, estimatedDurationMinutes);
        this.estimatedDurationMinutes = safeMinutes;
        this.estimatedDurationSeconds = safeMinutes * 60;
        this.navigationElapsedMillis = 0L;
        this.completedDurationSeconds = null;
    }

    private static String resolveInitialName(String id, String code) {
        if (code == null || code.trim().isEmpty()) {
            return null;
        }
        String trimmed = code.trim();
        String defaultPrefix = "ROTA-ORBI-" + id;
        if (trimmed.equalsIgnoreCase(defaultPrefix)) {
            return null;
        }
        return trimmed;
    }

    public String getId() {
        return id;
    }

    public long getNumericId() {
        try {
            return Long.parseLong(id.replaceAll("\\D+", ""));
        } catch (Exception e) {
            return 1L;
        }
    }

    public String getCode() {
        return getDisplayName();
    }

    public void setCode(String code) {
        if (code != null && !code.trim().isEmpty()) {
            this.code = code.trim();
        }
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        if (name != null && !name.trim().isEmpty()) {
            this.name = name.trim();
            this.code = this.name;
        } else {
            this.name = null;
            this.code = "ROTA-ORBI-" + id;
        }
    }

    public boolean hasCustomName() {
        return name != null && !name.trim().isEmpty();
    }

    public String getDisplayName() {
        if (name != null && !name.trim().isEmpty()) {
            return name.trim();
        }
        if (code != null && !code.trim().isEmpty()) {
            return code.trim();
        }
        return "ROTA-ORBI-" + id;
    }

    public String getDriverId() {
        return driverId;
    }

    public RouteStatus getStatus() {
        return status;
    }

    public void setStatus(RouteStatus status) {
        this.status = status;
    }

    public int getEstimatedDurationMinutes() {
        return Math.max(1, estimatedDurationMinutes);
    }

    public void setEstimatedDurationMinutes(int estimatedDurationMinutes) {
        int safeMinutes = Math.max(1, estimatedDurationMinutes);
        this.estimatedDurationMinutes = safeMinutes;
        this.estimatedDurationSeconds = safeMinutes * 60;
    }

    public int getEstimatedDurationSeconds() {
        return Math.max(60, estimatedDurationSeconds);
    }

    public void setEstimatedDurationSeconds(int estimatedDurationSeconds) {
        if (estimatedDurationSeconds <= 0) return;
        this.estimatedDurationSeconds = estimatedDurationSeconds;
        this.estimatedDurationMinutes = Math.max(1, (int) Math.round(estimatedDurationSeconds / 60.0));
    }

    public long getNavigationElapsedMillis() {
        return navigationElapsedMillis;
    }

    public long getNavigationElapsedSeconds() {
        if (navigationElapsedMillis <= 0L) return 0L;
        return Math.max(1L, Math.round(navigationElapsedMillis / 1000.0));
    }

    public void setNavigationElapsedMillis(long navigationElapsedMillis) {
        if (this.completedDurationSeconds != null) {
            return;
        }
        this.navigationElapsedMillis = Math.max(0L, navigationElapsedMillis);
    }

    /**
     * Soma tempo real contabilizado durante o uso da tela de navegação do app.
     * Ignora acréscimos caso a rota já tenha sido concluída e seu tempo final registrado.
     */
    public long addNavigationElapsedMillis(long deltaMillis) {
        if (this.completedDurationSeconds != null || deltaMillis <= 0L) {
            return this.navigationElapsedMillis;
        }
        this.navigationElapsedMillis += deltaMillis;
        return this.navigationElapsedMillis;
    }

    /**
     * Retorna o tempo final registrado na coluna de conclusão da rota (em segundos),
     * ou {@code null} enquanto a rota ainda não tiver sido concluída.
     */
    public Long getCompletedDurationSeconds() {
        return completedDurationSeconds;
    }

    public Integer getCompletedDurationMinutes() {
        if (completedDurationSeconds == null) return null;
        return (int) Math.max(1L, Math.round(completedDurationSeconds / 60.0));
    }

    public boolean isCompletedDurationRecorded() {
        return completedDurationSeconds != null;
    }

    /**
     * Registra o tempo final da rota em coluna separada ao concluir a rota.
     * Este campo é estritamente IMUTÁVEL: uma vez definido, chamadas subsequentes são ignoradas.
     *
     * @param durationSeconds Tempo total em segundos contabilizado durante a navegação.
     * @return {@code true} se o valor foi registrado agora; {@code false} se já estava bloqueado/imutável.
     */
    public boolean recordCompletedDuration(long durationSeconds) {
        if (this.completedDurationSeconds != null) {
            return false;
        }
        this.completedDurationSeconds = Math.max(0L, durationSeconds);
        return true;
    }

    /**
     * Registra como tempo final imutável da rota o tempo acumulado na navegação até o momento.
     */
    public boolean recordCompletedDurationFromNavigation() {
        return recordCompletedDuration(getNavigationElapsedSeconds());
    }

    public String getFormattedCompletedDuration() {
        if (completedDurationSeconds == null) {
            return "—";
        }
        return formatDurationSeconds(completedDurationSeconds);
    }

    /**
     * Formata a estimativa da rota conforme o padrão:
     * - Menor que 60m: formato em minutos ("45 min")
     * - Passou de 60m: formato de hora ("1h", "1h 15min")
     * - Passou de 24h: formato de dias ("1d", "1d 2h", "1d 2h 15min")
     */
    public static String formatEstimateMinutes(long totalMinutes) {
        long safe = Math.max(0L, totalMinutes);
        if (safe < 60L) {
            return String.format(Locale.getDefault(), "%d min", safe);
        }

        long days = safe / 1440L;
        long rem = safe % 1440L;
        long hours = rem / 60L;
        long mins = rem % 60L;

        if (days >= 1L) {
            StringBuilder sb = new StringBuilder();
            sb.append(days).append("d");
            if (hours > 0L) {
                sb.append(" ").append(hours).append("h");
            }
            if (mins > 0L) {
                sb.append(" ").append(mins).append("min");
            }
            return sb.toString();
        }

        if (mins == 0L) {
            return String.format(Locale.getDefault(), "%dh", hours);
        }
        return String.format(Locale.getDefault(), "%dh %dmin", hours, mins);
    }

    public static String formatEstimateSeconds(long totalSeconds) {
        long minutes = Math.max(1L, Math.round(totalSeconds / 60.0));
        return formatEstimateMinutes(minutes);
    }

    public String getFormattedEstimatedDuration() {
        return formatEstimateMinutes(getEstimatedDurationMinutes());
    }

    public static String formatDurationSeconds(long totalSeconds) {
        long safe = Math.max(0L, totalSeconds);
        if (safe < 60L) {
            return String.format(Locale.getDefault(), "%d s", safe);
        }
        if (safe < 3600L) {
            long min = safe / 60L;
            long sec = safe % 60L;
            if (sec == 0L) {
                return String.format(Locale.getDefault(), "%d min", min);
            }
            return String.format(Locale.getDefault(), "%d min %d s", min, sec);
        }
        long hours = safe / 3600L;
        long min = (safe % 3600L) / 60L;
        if (min == 0L) {
            return String.format(Locale.getDefault(), "%dh", hours);
        }
        return String.format(Locale.getDefault(), "%dh %d min", hours, min);
    }

    /**
     * Calcula a estimativa real em segundos baseada nas coordenadas das paradas pendentes da rota.
     * Considera fator de sinuosidade viária urbana (1.35x) sobre a distância geodésica,
     * velocidade média operacional de 30 km/h (8.33 m/s) e tempo de manobra/atendimento por parada.
     */
    public int calculateRealEstimateFromWaypointsSeconds(Double driverLat, Double driverLon) {
        if (waypoints == null || waypoints.isEmpty()) {
            return estimatedDurationSeconds > 0 ? estimatedDurationSeconds : 60;
        }

        List<Waypoint> pending = new ArrayList<>();
        for (Waypoint w : waypoints) {
            if (!w.isTerminal()) {
                pending.add(w);
            }
        }

        if (pending.isEmpty()) {
            // Todas as paradas já foram concluídas: preserva a última estimativa válida da rota
            return Math.max(60, estimatedDurationSeconds);
        }

        double totalRoadMeters = 0.0;
        double prevLat;
        double prevLon;
        int startIndex = 0;

        if (driverLat != null && driverLon != null && isValidCoordinate(driverLat, driverLon)) {
            prevLat = driverLat;
            prevLon = driverLon;
        } else {
            Waypoint first = pending.get(0);
            prevLat = first.getLatitude();
            prevLon = first.getLongitude();
            startIndex = 1;

            // Se só resta 1 parada e ainda não há GPS do motorista, usa a parada anterior como referência
            if (pending.size() == 1 && waypoints.size() > 1) {
                for (int i = waypoints.size() - 1; i >= 0; i--) {
                    Waypoint candidate = waypoints.get(i);
                    if (candidate.getDeliveryId() != first.getDeliveryId()
                            && isValidCoordinate(candidate.getLatitude(), candidate.getLongitude())) {
                        prevLat = candidate.getLatitude();
                        prevLon = candidate.getLongitude();
                        startIndex = 0;
                        break;
                    }
                }
            }
        }

        for (int i = startIndex; i < pending.size(); i++) {
            Waypoint wp = pending.get(i);
            if (isValidCoordinate(prevLat, prevLon) && isValidCoordinate(wp.getLatitude(), wp.getLongitude())) {
                double airMeters = haversineMeters(prevLat, prevLon, wp.getLatitude(), wp.getLongitude());
                totalRoadMeters += airMeters * 1.35; // Fator de malha viária urbana
                prevLat = wp.getLatitude();
                prevLon = wp.getLongitude();
            }
        }

        // Caso exista apenas 1 parada sem deslocamento anterior mensurável, estima deslocamento urbano base de 1.8 km
        if (totalRoadMeters < 50.0) {
            totalRoadMeters = pending.size() * 1800.0;
        }

        double drivingSeconds = totalRoadMeters / 8.33; // ~30 km/h em trânsito urbano
        double stopHandlingSeconds = pending.size() * 90.0; // ~1.5 min de aproximação/estacionamento por parada
        return Math.max(60, (int) Math.round(drivingSeconds + stopHandlingSeconds));
    }

    /**
     * Calcula o tempo estimado restante (em segundos) para os trechos subsequentes após a parada atual.
     */
    public int calculateSubsequentPendingLegsSeconds(long currentDeliveryId) {
        if (waypoints == null || waypoints.size() < 2) return 0;

        List<Waypoint> remainingFromCurrent = new ArrayList<>();
        boolean foundCurrent = false;
        for (Waypoint w : waypoints) {
            if (w.getDeliveryId() == currentDeliveryId) {
                foundCurrent = true;
                remainingFromCurrent.add(w);
            } else if (foundCurrent && !w.isTerminal()) {
                remainingFromCurrent.add(w);
            }
        }

        if (remainingFromCurrent.size() < 2) return 0;

        double totalRoadMeters = 0.0;
        for (int i = 0; i < remainingFromCurrent.size() - 1; i++) {
            Waypoint a = remainingFromCurrent.get(i);
            Waypoint b = remainingFromCurrent.get(i + 1);
            if (isValidCoordinate(a.getLatitude(), a.getLongitude())
                    && isValidCoordinate(b.getLatitude(), b.getLongitude())) {
                totalRoadMeters += haversineMeters(
                        a.getLatitude(), a.getLongitude(),
                        b.getLatitude(), b.getLongitude()
                ) * 1.35;
            } else {
                totalRoadMeters += 1800.0;
            }
        }

        int subsequentStopsCount = remainingFromCurrent.size() - 1;
        double drivingSeconds = totalRoadMeters / 8.33;
        double stopHandlingSeconds = subsequentStopsCount * 90.0;
        return (int) Math.round(drivingSeconds + stopHandlingSeconds);
    }

    private static boolean isValidCoordinate(double lat, double lon) {
        return Math.abs(lat) > 0.0001 || Math.abs(lon) > 0.0001;
    }

    public static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        final double R = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return R * c;
    }

    public List<Waypoint> getWaypoints() {
        return waypoints;
    }

    public void setWaypoints(List<Waypoint> waypoints) {
        this.waypoints = waypoints != null ? waypoints : new ArrayList<>();
        assignEndpointRoles();
    }

    /**
     * Classifica automaticamente o primeiro ponto como Partida/Retirada (P),
     * os pontos intermediários como Paradas de Entrega (1..N) e o último ponto como Chegada/Retorno (C).
     * OBS: Partida (P) e Chegada (C) nunca são contabilizados como paradas de entrega.
     */
    public void assignEndpointRoles() {
        if (waypoints == null || waypoints.isEmpty()) return;
        int n = waypoints.size();
        if (n >= 3) {
            for (int i = 0; i < n; i++) {
                Waypoint w = waypoints.get(i);
                w.setSequenceOrder(i + 1);
                if (i == 0) {
                    w.setPickupPoint(true);
                    w.setReturnPoint(false);
                    w.setDeliveryStopNumber(0);
                    w.setRecipientName("Ponto de Partida · Retirada");
                } else if (i == n - 1) {
                    w.setPickupPoint(false);
                    w.setReturnPoint(true);
                    w.setDeliveryStopNumber(0);
                    w.setRecipientName("Ponto de Chegada · Retorno");
                } else {
                    w.setPickupPoint(false);
                    w.setReturnPoint(false);
                    w.setDeliveryStopNumber(i);
                    String currentName = w.getRecipientName();
                    if (currentName == null || currentName.startsWith("Destinatário #") || currentName.startsWith("Ponto de ")) {
                        w.setRecipientName(String.format(Locale.getDefault(), "Destinatário #%02d", i));
                    }
                }
            }
        } else {
            for (int i = 0; i < n; i++) {
                Waypoint w = waypoints.get(i);
                w.setSequenceOrder(i + 1);
                w.setPickupPoint(false);
                w.setReturnPoint(false);
                w.setDeliveryStopNumber(i + 1);
            }
        }
    }

    public boolean isPickupCompleted() {
        if (waypoints == null || waypoints.isEmpty()) return true;
        for (Waypoint w : waypoints) {
            if (w.isPickupPoint()) {
                return w.isTerminal();
            }
        }
        return true;
    }

    public int getTotalWaypoints() {
        if (waypoints == null || waypoints.isEmpty()) return 0;
        int deliveryCount = 0;
        for (Waypoint w : waypoints) {
            if (w.isDeliveryStop()) {
                deliveryCount++;
            }
        }
        return deliveryCount > 0 ? deliveryCount : waypoints.size();
    }

    public int getCompletedWaypoints() {
        if (waypoints == null || waypoints.isEmpty()) return 0;
        boolean hasDeliveryStops = false;
        int count = 0;
        for (Waypoint w : waypoints) {
            if (w.isDeliveryStop()) {
                hasDeliveryStops = true;
                if (w.isDelivered()) {
                    count++;
                }
            }
        }
        if (hasDeliveryStops) return count;
        for (Waypoint w : waypoints) {
            if (w.isDelivered()) {
                count++;
            }
        }
        return count;
    }

    public int getRemainingWaypoints() {
        if (waypoints == null || waypoints.isEmpty()) return 0;
        boolean hasDeliveryStops = false;
        int count = 0;
        for (Waypoint w : waypoints) {
            if (w.isDeliveryStop()) {
                hasDeliveryStops = true;
                if (!w.isTerminal()) {
                    count++;
                }
            }
        }
        if (hasDeliveryStops) return count;
        for (Waypoint w : waypoints) {
            if (!w.isTerminal()) {
                count++;
            }
        }
        return count;
    }

    public boolean areAllWaypointsHandled() {
        if (waypoints == null || waypoints.isEmpty()) return false;
        for (Waypoint w : waypoints) {
            if (!w.isTerminal()) {
                return false;
            }
        }
        return true;
    }

    public Waypoint getNextPendingWaypoint() {
        if (waypoints == null) return null;
        for (Waypoint w : waypoints) {
            if (!w.isTerminal()) {
                return w;
            }
        }
        return null;
    }

    /**
     * Move a parada de entrega para o final da fila de entregas (antes do ponto de chegada C).
     * Pontos de partida (P) e chegada (C) não podem ser pulados/reordenados.
     */
    public boolean postponeWaypoint(long deliveryId) {
        int targetIndex = -1;
        for (int i = 0; i < waypoints.size(); i++) {
            if (waypoints.get(i).getDeliveryId() == deliveryId) {
                targetIndex = i;
                break;
            }
        }

        if (targetIndex >= 0 && targetIndex < waypoints.size()) {
            if (waypoints.get(targetIndex).isEndpoint()) {
                return false;
            }
            Waypoint target = waypoints.remove(targetIndex);
            int insertIndex = waypoints.size();
            if (!waypoints.isEmpty() && waypoints.get(waypoints.size() - 1).isReturnPoint()) {
                insertIndex = waypoints.size() - 1;
            }
            waypoints.add(insertIndex, target);
            assignEndpointRoles();
            return true;
        }
        return false;
    }
}
