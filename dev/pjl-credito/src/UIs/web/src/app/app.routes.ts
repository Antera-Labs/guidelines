import { inject } from '@angular/core';
import { Router, Routes } from '@angular/router';
import { Sesion, requiereSesion } from './nucleo/api';
import { Shell } from './shell';

export const routes: Routes = [
  // Portada pública; con la sesión abierta se va directo al panel.
  {
    path: '',
    pathMatch: 'full',
    title: 'Bienvenidos a CréditoScore',
    canActivate: [() => (inject(Sesion).token() ? inject(Router).createUrlTree(['/panel']) : true)],
    loadComponent: () => import('./paginas/bienvenida').then((m) => m.Bienvenida),
  },
  {
    path: 'cargando',
    title: 'Bienvenidos a CréditoScore',
    canActivate: [requiereSesion],
    loadComponent: () => import('./paginas/carga').then((m) => m.Carga),
  },
  {
    path: 'ingreso',
    title: 'Ingreso · CréditoScore',
    loadComponent: () => import('./paginas/ingreso').then((m) => m.Ingreso),
  },
  {
    path: 'recuperar',
    title: 'Recuperar clave · CréditoScore',
    loadComponent: () => import('./paginas/recuperar').then((m) => m.Recuperar),
  },
  {
    path: 'restablecer',
    title: 'Nueva clave · CréditoScore',
    loadComponent: () => import('./paginas/restablecer').then((m) => m.Restablecer),
  },
  {
    path: '',
    component: Shell,
    canActivate: [requiereSesion],
    children: [
      {
        path: 'panel',
        title: 'Panel · CréditoScore',
        loadComponent: () => import('./paginas/panel').then((m) => m.Panel),
      },
      {
        path: 'solicitudes',
        title: 'Bandeja · CréditoScore',
        loadComponent: () => import('./paginas/bandeja').then((m) => m.Bandeja),
      },
      {
        path: 'comite',
        title: 'Comité · CréditoScore',
        loadComponent: () => import('./paginas/bandeja').then((m) => m.Bandeja),
        data: { comite: true },
      },
      {
        path: 'solicitudes/nueva',
        title: 'Nueva solicitud · CréditoScore',
        loadComponent: () => import('./paginas/nueva-solicitud').then((m) => m.NuevaSolicitud),
      },
      {
        path: 'solicitudes/:id',
        title: 'Expediente · CréditoScore',
        loadComponent: () => import('./paginas/expediente').then((m) => m.Expediente),
      },
      {
        path: 'cartera',
        title: 'Cartera · CréditoScore',
        loadComponent: () => import('./paginas/cartera').then((m) => m.Cartera),
      },
      {
        path: 'cartera/:id',
        title: 'Crédito · CréditoScore',
        loadComponent: () => import('./paginas/credito').then((m) => m.Credito),
      },
      {
        path: 'provisiones',
        title: 'Provisiones · CréditoScore',
        loadComponent: () => import('./paginas/provisiones').then((m) => m.Provisiones),
      },
      {
        path: 'tarifario',
        title: 'Tarifario · CréditoScore',
        loadComponent: () => import('./paginas/tarifario').then((m) => m.Tarifario),
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
