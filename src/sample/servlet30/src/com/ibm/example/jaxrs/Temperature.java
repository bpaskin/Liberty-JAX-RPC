package com.ibm.example.jaxrs;

import java.rmi.Remote;
import java.rmi.RemoteException;

public interface Temperature extends Remote {
    double fahrenheit(double celsius) throws RemoteException;
}
