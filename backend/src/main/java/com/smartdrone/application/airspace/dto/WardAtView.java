package com.smartdrone.application.airspace.dto;

/** Phường/xã chứa một điểm; code và name null nếu điểm nằm ngoài mọi ranh giới đã biết. */
public record WardAtView(String code, String name, boolean noFly) { }
