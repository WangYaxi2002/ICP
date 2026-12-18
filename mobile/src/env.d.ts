declare module 'icp-business' {
  const component: import('vue').Component
  export default component
}
declare module 'icp-hero' {
  const url: string
  export default url
}
interface Window {
  IcpNative?: {
    server():string
    storageVersion?(): number
    online?(): boolean
    invoke(serial:number, payload:string):void
  }
  icpResult: (serial:number, status:number, data:string)=>void
}
