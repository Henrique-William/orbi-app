package com.orbi.orbi_app.data.remote.dto;

import com.google.gson.annotations.SerializedName;

public class RouteUpdateDto {
    @SerializedName("name")
    private final String name;

    @SerializedName("estimatedDurationSeconds")
    private final Integer estimatedDurationSeconds;

    @SerializedName("completedDurationSeconds")
    private final Long completedDurationSeconds;

    public RouteUpdateDto(String name) {
        this(name, null, null);
    }

    public RouteUpdateDto(Integer estimatedDurationSeconds, Long completedDurationSeconds) {
        this(null, estimatedDurationSeconds, completedDurationSeconds);
    }

    public RouteUpdateDto(String name, Integer estimatedDurationSeconds, Long completedDurationSeconds) {
        this.name = name;
        this.estimatedDurationSeconds = estimatedDurationSeconds;
        this.completedDurationSeconds = completedDurationSeconds;
    }

    public String getName() {
        return name;
    }

    public Integer getEstimatedDurationSeconds() {
        return estimatedDurationSeconds;
    }

    public Long getCompletedDurationSeconds() {
        return completedDurationSeconds;
    }
}
