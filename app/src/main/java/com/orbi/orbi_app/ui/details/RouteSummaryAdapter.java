package com.orbi.orbi_app.ui.details;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.orbi.orbi_app.R;
import com.orbi.orbi_app.model.Route;
import com.orbi.orbi_app.ui.common.StatusStyles;

/** Cabeçalho (item único) com o resumo da rota, exibido acima da timeline de paradas. */
public class RouteSummaryAdapter extends RecyclerView.Adapter<RouteSummaryAdapter.SummaryViewHolder> {

    public interface OnRouteNameClickListener {
        void onRouteNameClick(Route route);
    }

    @Nullable
    private Route route;
    @Nullable
    private OnRouteNameClickListener onRouteNameClickListener;

    public RouteSummaryAdapter() {
    }

    public RouteSummaryAdapter(@Nullable OnRouteNameClickListener onRouteNameClickListener) {
        this.onRouteNameClickListener = onRouteNameClickListener;
    }

    public void setOnRouteNameClickListener(@Nullable OnRouteNameClickListener listener) {
        this.onRouteNameClickListener = listener;
    }

    public void setRoute(@Nullable Route route) {
        boolean hadItem = this.route != null;
        this.route = route;
        if (route == null && hadItem) {
            notifyItemRemoved(0);
        } else if (route != null && !hadItem) {
            notifyItemInserted(0);
        } else if (route != null) {
            notifyItemChanged(0);
        }
    }

    @NonNull
    @Override
    public SummaryViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.header_route_summary, parent, false);
        return new SummaryViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull SummaryViewHolder holder, int position) {
        if (route != null) holder.bind(route, onRouteNameClickListener);
    }

    @Override
    public int getItemCount() {
        return route == null ? 0 : 1;
    }

    static class SummaryViewHolder extends RecyclerView.ViewHolder {
        private final View layoutRouteNameContainer;
        private final TextView tvRouteSummaryCode;
        private final TextView tvHeaderStatus;
        private final TextView tvStatTotal;
        private final TextView tvStatCompleted;
        private final TextView tvStatDuration;
        private final TextView tvStatCompletedDuration;
        private final View statTotal;
        private final View statCompleted;
        private final View statDuration;
        private final View statCompletedDuration;
        private final LinearProgressIndicator progressBarDetails;

        SummaryViewHolder(@NonNull View itemView) {
            super(itemView);
            layoutRouteNameContainer = itemView.findViewById(R.id.layoutRouteNameContainer);
            tvRouteSummaryCode = itemView.findViewById(R.id.tvRouteSummaryCode);
            tvHeaderStatus = itemView.findViewById(R.id.tvHeaderStatus);
            tvStatTotal = itemView.findViewById(R.id.tvStatTotal);
            tvStatCompleted = itemView.findViewById(R.id.tvStatCompleted);
            tvStatDuration = itemView.findViewById(R.id.tvStatDuration);
            tvStatCompletedDuration = itemView.findViewById(R.id.tvStatCompletedDuration);
            statTotal = itemView.findViewById(R.id.statTotal);
            statCompleted = itemView.findViewById(R.id.statCompleted);
            statDuration = itemView.findViewById(R.id.statDuration);
            statCompletedDuration = itemView.findViewById(R.id.statCompletedDuration);
            progressBarDetails = itemView.findViewById(R.id.progressBarDetails);
        }

        void bind(Route route, @Nullable OnRouteNameClickListener listener) {
            Context context = itemView.getContext();
            int total = route.getTotalWaypoints();
            int completed = route.getCompletedWaypoints();
            int minutes = route.getEstimatedDurationMinutes();
            int percent = total > 0 ? (completed * 100) / total : 0;

            String displayName = route.getDisplayName();
            tvRouteSummaryCode.setText(displayName);
            StatusStyles.applyPill(tvHeaderStatus, StatusStyles.of(route.getStatus()));

            if (layoutRouteNameContainer != null) {
                layoutRouteNameContainer.setOnClickListener(v -> {
                    if (listener != null) {
                        listener.onRouteNameClick(route);
                    }
                });
            }

            tvStatTotal.setText(String.valueOf(total));
            tvStatCompleted.setText(String.valueOf(completed));
            tvStatDuration.setText(context.getString(R.string.route_duration, minutes));

            String completedDurationLabel = route.isCompletedDurationRecorded()
                    ? route.getFormattedCompletedDuration()
                    : context.getString(R.string.stat_duration_empty);
            if (tvStatCompletedDuration != null) {
                tvStatCompletedDuration.setText(completedDurationLabel);
            }

            // Cada métrica é lida como "valor rótulo" por leitores de tela
            statTotal.setContentDescription(total + " " + context.getString(R.string.stat_stops));
            statCompleted.setContentDescription(completed + " " + context.getString(R.string.stat_completed));
            statDuration.setContentDescription(context.getString(R.string.stat_duration) + " "
                    + context.getString(R.string.route_duration, minutes));
            if (statCompletedDuration != null) {
                statCompletedDuration.setContentDescription(context.getString(R.string.stat_completed_duration) + " "
                        + completedDurationLabel);
            }

            progressBarDetails.setProgressCompat(percent, true);
            progressBarDetails.setContentDescription(context.getString(R.string.cd_route_progress, percent));
        }
    }
}
