package com.ibm.example.jaxrs;

import java.rmi.Remote;
import java.rmi.RemoteException;

public interface Echo extends Remote {
    String echo(String text) throws RemoteException;
}
