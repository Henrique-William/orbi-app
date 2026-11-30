package com.orbi.orbi_app.data.local;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;

import androidx.annotation.Nullable;

/**
 * Armazenamento local persistente (SQLite) do Orbi App para metadados e tempos da rota.
 *
 * Mantém colunas separadas para:
 * - {@code route_name}: Nome personalizado da rota.
 * - {@code estimated_duration_seconds}: Estimativa real de tempo da rota, atualizada dinamicamente.
 * - {@code navigation_elapsed_millis}: Tempo real contabilizado durante o uso da tela de navegação.
 * - {@code completed_duration_seconds}: Coluna separada e estritamente IMUTÁVEL preenchida ao concluir a rota.
 */
public class RouteLocalStore extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "orbi_route_metrics.db";
    private static final int DATABASE_VERSION = 1;

    public static final String TABLE_ROUTE_METRICS = "tb_route_metrics";
    public static final String COL_ROUTE_ID = "route_id";
    public static final String COL_ROUTE_NAME = "route_name";
    public static final String COL_ESTIMATED_DURATION_SECONDS = "estimated_duration_seconds";
    public static final String COL_NAVIGATION_ELAPSED_MILLIS = "navigation_elapsed_millis";
    public static final String COL_COMPLETED_DURATION_SECONDS = "completed_duration_seconds";
    public static final String COL_UPDATED_AT = "updated_at";

    private static RouteLocalStore instance;

    public static class RouteMetricsRecord {
        public final String routeId;
        @Nullable
        public final String routeName;
        @Nullable
        public final Integer estimatedDurationSeconds;
        public final long navigationElapsedMillis;
        @Nullable
        public final Long completedDurationSeconds;

        public RouteMetricsRecord(
                String routeId,
                @Nullable String routeName,
                @Nullable Integer estimatedDurationSeconds,
                long navigationElapsedMillis,
                @Nullable Long completedDurationSeconds
        ) {
            this.routeId = routeId;
            this.routeName = routeName;
            this.estimatedDurationSeconds = estimatedDurationSeconds;
            this.navigationElapsedMillis = Math.max(0L, navigationElapsedMillis);
            this.completedDurationSeconds = completedDurationSeconds;
        }
    }

    private RouteLocalStore(Context context) {
        super(context.getApplicationContext(), DATABASE_NAME, null, DATABASE_VERSION);
    }

    public static synchronized RouteLocalStore getInstance(Context context) {
        if (instance == null) {
            instance = new RouteLocalStore(context);
        }
        return instance;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_ROUTE_METRICS + " ("
                + COL_ROUTE_ID + " TEXT PRIMARY KEY, "
                + COL_ROUTE_NAME + " TEXT, "
                + COL_ESTIMATED_DURATION_SECONDS + " INTEGER, "
                + COL_NAVIGATION_ELAPSED_MILLIS + " INTEGER NOT NULL DEFAULT 0, "
                + COL_COMPLETED_DURATION_SECONDS + " INTEGER, "
                + COL_UPDATED_AT + " INTEGER NOT NULL DEFAULT 0"
                + ")");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        onCreate(db);
    }

    private void ensureRowExists(SQLiteDatabase db, String routeId) {
        ContentValues cv = new ContentValues();
        cv.put(COL_ROUTE_ID, routeId);
        cv.put(COL_UPDATED_AT, System.currentTimeMillis());
        db.insertWithOnConflict(TABLE_ROUTE_METRICS, null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    @Nullable
    public synchronized RouteMetricsRecord getMetrics(String routeId) {
        if (TextUtils.isEmpty(routeId)) return null;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(
                TABLE_ROUTE_METRICS,
                new String[]{
                        COL_ROUTE_ID,
                        COL_ROUTE_NAME,
                        COL_ESTIMATED_DURATION_SECONDS,
                        COL_NAVIGATION_ELAPSED_MILLIS,
                        COL_COMPLETED_DURATION_SECONDS
                },
                COL_ROUTE_ID + " = ?",
                new String[]{routeId},
                null,
                null,
                null
        )) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.isNull(1) ? null : cursor.getString(1);
                Integer estSeconds = cursor.isNull(2) ? null : cursor.getInt(2);
                long navMillis = cursor.isNull(3) ? 0L : cursor.getLong(3);
                Long completedSeconds = cursor.isNull(4) ? null : cursor.getLong(4);
                return new RouteMetricsRecord(routeId, name, estSeconds, navMillis, completedSeconds);
            }
        }
        return null;
    }

    /**
     * Salva ou atualiza o nome personalizado da rota localmente.
     */
    public synchronized void saveRouteName(String routeId, @Nullable String routeName) {
        if (TextUtils.isEmpty(routeId)) return;
        SQLiteDatabase db = getWritableDatabase();
        ensureRowExists(db, routeId);

        ContentValues cv = new ContentValues();
        if (routeName != null && !routeName.trim().isEmpty()) {
            cv.put(COL_ROUTE_NAME, routeName.trim());
        } else {
            cv.putNull(COL_ROUTE_NAME);
        }
        cv.put(COL_UPDATED_AT, System.currentTimeMillis());
        db.update(TABLE_ROUTE_METRICS, cv, COL_ROUTE_ID + " = ?", new String[]{routeId});
    }

    /**
     * Atualiza dinamicamente a estimativa de tempo da rota (em segundos) na coluna de estimativa.
     */
    public synchronized void saveEstimatedDurationSeconds(String routeId, int estimatedSeconds) {
        if (TextUtils.isEmpty(routeId) || estimatedSeconds <= 0) return;
        SQLiteDatabase db = getWritableDatabase();
        ensureRowExists(db, routeId);

        ContentValues cv = new ContentValues();
        cv.put(COL_ESTIMATED_DURATION_SECONDS, estimatedSeconds);
        cv.put(COL_UPDATED_AT, System.currentTimeMillis());
        db.update(TABLE_ROUTE_METRICS, cv, COL_ROUTE_ID + " = ?", new String[]{routeId});
    }

    /**
     * Incrementa o tempo contabilizado durante o uso da tela de navegação do app.
     * Se a rota já foi concluída (coluna {@code completed_duration_seconds} preenchida),
     * não contabiliza tempo adicional.
     *
     * @return Novo total acumulado em milissegundos.
     */
    public synchronized long addNavigationElapsedMillis(String routeId, long deltaMillis) {
        if (TextUtils.isEmpty(routeId) || deltaMillis <= 0L) {
            RouteMetricsRecord rec = getMetrics(routeId);
            return rec != null ? rec.navigationElapsedMillis : 0L;
        }
        SQLiteDatabase db = getWritableDatabase();
        ensureRowExists(db, routeId);

        RouteMetricsRecord existing = getMetrics(routeId);
        if (existing != null && existing.completedDurationSeconds != null) {
            return existing.navigationElapsedMillis;
        }

        long currentMillis = existing != null ? existing.navigationElapsedMillis : 0L;
        long updatedMillis = currentMillis + deltaMillis;

        ContentValues cv = new ContentValues();
        cv.put(COL_NAVIGATION_ELAPSED_MILLIS, updatedMillis);
        cv.put(COL_UPDATED_AT, System.currentTimeMillis());
        db.update(
                TABLE_ROUTE_METRICS,
                cv,
                COL_ROUTE_ID + " = ? AND " + COL_COMPLETED_DURATION_SECONDS + " IS NULL",
                new String[]{routeId}
        );
        return updatedMillis;
    }

    /**
     * Registra o tempo final da rota na coluna {@code completed_duration_seconds} ao concluir a rota.
     * Esta coluna é estritamente IMUTÁVEL: a cláusula {@code WHERE completed_duration_seconds IS NULL}
     * garante no nível do banco de dados que o valor jamais seja sobrescrito após registrado.
     *
     * @return {@code true} se o registro foi gravado agora, {@code false} se já existia valor imutável.
     */
    public synchronized boolean recordCompletedDurationSeconds(String routeId, long completedSeconds) {
        if (TextUtils.isEmpty(routeId)) return false;
        SQLiteDatabase db = getWritableDatabase();
        ensureRowExists(db, routeId);

        RouteMetricsRecord existing = getMetrics(routeId);
        if (existing != null && existing.completedDurationSeconds != null) {
            return false; // Imutável: já registrado anteriormente
        }

        long safeSeconds = Math.max(0L, completedSeconds);
        ContentValues cv = new ContentValues();
        cv.put(COL_COMPLETED_DURATION_SECONDS, safeSeconds);
        cv.put(COL_UPDATED_AT, System.currentTimeMillis());

        int rowsAffected = db.update(
                TABLE_ROUTE_METRICS,
                cv,
                COL_ROUTE_ID + " = ? AND " + COL_COMPLETED_DURATION_SECONDS + " IS NULL",
                new String[]{routeId}
        );
        return rowsAffected > 0;
    }

    public synchronized void clearAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete(TABLE_ROUTE_METRICS, null, null);
    }
}
