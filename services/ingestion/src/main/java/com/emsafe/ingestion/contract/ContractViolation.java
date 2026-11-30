package com.emsafe.ingestion.contract;

/** El mensaje no cumple el contrato MQTT: se descarta con un aviso, porque reintentarlo fallaría igual. */
public class ContractViolation extends RuntimeException {
    public ContractViolation(String message) {
        super(message);
    }
}
