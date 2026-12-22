package com.rootbridge.zhixiang.userpermissions.entity;
import lombok.Data;

@Data
public class ReturnInformation {

    private Integer code;
    private Object data;
    private String msg;


    public static ReturnInformation of(Integer code, Object data, String msg){
        ReturnInformation returnInformation = new ReturnInformation();
        returnInformation.setCode(code);
        returnInformation.setData(data);
        returnInformation.setMsg(msg);
        return returnInformation;
    }
}
