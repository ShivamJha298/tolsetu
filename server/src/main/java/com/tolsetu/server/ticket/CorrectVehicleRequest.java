package com.tolsetu.server.ticket;

public record CorrectVehicleRequest(String vehicleNo, String reason, Long version) {
}
