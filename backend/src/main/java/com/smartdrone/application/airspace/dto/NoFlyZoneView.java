package com.smartdrone.application.airspace.dto;

import java.util.List;

/** Ranh giới một phường/xã: polygons[đa giác][vòng][điểm] = [kinh độ, vĩ độ] (vòng đầu là biên ngoài). */
public record NoFlyZoneView(String code, String name, List<double[][][]> polygons) { }
