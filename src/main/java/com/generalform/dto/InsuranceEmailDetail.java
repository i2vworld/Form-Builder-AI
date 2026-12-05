package com.generalform.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InsuranceEmailDetail {
    private String employeeId;
    private String employeeName;
    private String mobileNumber;
    private String email;
    private String status;
    private String error;
    private Boolean fileAttached;
}
