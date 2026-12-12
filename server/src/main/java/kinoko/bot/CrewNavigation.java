package kinoko.bot;

import kinoko.provider.map.*;
import java.util.*;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/** A small navigation graph built exclusively from native map geometry and physics.
 * Edges contain actual walks, ballistic jumps and rope climbs; there are no teleport edges.
 */
public final class CrewNavigation {
    public static final int FRAME_MS=50;
    public enum Motion { WALK, AIR, DROP, LADDER, ROPE }
    enum ClimbExit { DIRECTIONAL_JUMP, CLIMB_OR_DROP }
    public record Point(int x,int y,int foothold,Motion motion) {}
    public record Frame(Point point,int vx,int vy,int milliseconds) {}
    public record Edge(int from,int to,List<Frame> frames) {
        public int duration() { return frames.stream().mapToInt(Frame::milliseconds).sum(); }
    }
    public record GroundApproach(int node,List<Edge> edges) {}
    private final MapInfo map;
    private final PhysicsConstants physics;
    private final List<Point> points=new ArrayList<>();
    private final List<List<Edge>> edges=new ArrayList<>();
    private final Map<Integer,List<Integer>> surfaceNodes=new HashMap<>();
    private final Map<Integer,List<Integer>> ropeNodes=new HashMap<>();
    private final double walkSpeed,jumpSpeed;
    private final ClimbExit climbExit;
    private final Set<Integer> midClimbNodes=new HashSet<>();

    public CrewNavigation(MapInfo map,PhysicsConstants physics,int speed,int jump) {
        this(map,physics,speed,jump,ClimbExit.CLIMB_OR_DROP);
    }

    CrewNavigation(MapInfo map,PhysicsConstants physics,int speed,int jump,ClimbExit climbExit) {
        this.map=map;this.physics=physics;this.climbExit=climbExit;
        walkSpeed=physics.getWalkSpeed()*speed/100.0;
        jumpSpeed=physics.getJumpSpeed()*jump/100.0;
        if (!readGraph(speed,jump)) build();
    }
    public double walkSpeed() { return walkSpeed; }
    public List<Point> points() { return List.copyOf(points); }
    public List<Edge> edgesFrom(int index) { return List.copyOf(edges.get(index)); }
    public OptionalInt groundNode(int x,int y) {
        var surface=map.getFootholdBelow(x,y-3);
        if(surface.isEmpty())return OptionalInt.empty();
        return groundNodeOnFoothold(x, surface.get().getSn());
    }

    OptionalInt groundNodeOnFoothold(int x, int foothold) {
        var ids=surfaceNodes.get(foothold);
        if(ids==null)return OptionalInt.empty();
        return ids.stream().mapToInt(Integer::intValue).boxed().min(Comparator.comparingInt(i->Math.abs(points.get(i).x-x))).map(OptionalInt::of).orElse(OptionalInt.empty());
    }
    public List<Edge> route(int from,int to) {
        return route(from,to,null);
    }
    List<Edge> route(int from,int to,Predicate<Point> allowed) {
        return routeMatching(from,node->node==to,allowed).map(GroundApproach::edges).orElseGet(List::of);
    }

    /** Find the quickest reachable foothold satisfying the caller's actual attack range. */
    public Optional<GroundApproach> routeToGroundMatching(int from,Predicate<Point> acceptable) {
        return routeMatching(from,node->points.get(node).motion()==Motion.WALK && acceptable.test(points.get(node)),null);
    }

    private Optional<GroundApproach> routeMatching(int from,IntPredicate goal,Predicate<Point> allowed) {
        double[] distance=new double[points.size()];Arrays.fill(distance,Double.POSITIVE_INFINITY);distance[from]=0;
        Edge[] previous=new Edge[points.size()];
        record Visit(int node,double cost) {}
        var queue=new PriorityQueue<Visit>(Comparator.comparingDouble(Visit::cost));queue.add(new Visit(from,0));
        int to=-1;
        while(!queue.isEmpty()) {
            var visit=queue.remove();if(visit.cost!=distance[visit.node])continue;
            if(goal.test(visit.node)) {to=visit.node;break;}
            for(var edge:edges.get(visit.node)) {
                if(allowed!=null && edge.frames().stream().anyMatch(frame->!allowed.test(frame.point())))continue;
                double cost=visit.cost+edge.duration();
                if(climbExit==ClimbExit.CLIMB_OR_DROP && midClimbNodes.contains(edge.from())
                        && edge.frames().getFirst().point().motion()==Motion.AIR) cost+=6000;
                if(cost<distance[edge.to]) {distance[edge.to]=cost;previous[edge.to]=edge;queue.add(new Visit(edge.to,cost));}
            }
        }
        if(to<0)return Optional.empty();
        var result=new LinkedList<Edge>();for(int node=to;node!=from;) {var edge=previous[node];result.addFirst(edge);node=edge.from;}
        return Optional.of(new GroundApproach(to,List.copyOf(result)));
    }
    private int node(Point point) {int id=points.size();points.add(point);edges.add(new ArrayList<>());return id;}
    private void edge(int from,int to,List<Frame> frames) {if(from!=to&&!frames.isEmpty())edges.get(from).add(new Edge(from,to,List.copyOf(frames)));}
    private void build() {
        for(var fh:map.getFootholds()) {
            if(fh.isWall()||fh.getX2()<=fh.getX1())continue;
            var xs=new TreeSet<Integer>();xs.add(fh.getX1());xs.add(fh.getX2());
            for(int x=fh.getX1()+24;x<fh.getX2();x+=24)xs.add(x);
            for(var rope:map.getLadderRopes())if(rope.getX()>=fh.getX1()&&rope.getX()<=fh.getX2())xs.add(rope.getX());
            var ids=new ArrayList<Integer>();for(int x:xs)ids.add(node(new Point(x,fh.getYFromX(x),fh.getSn(),Motion.WALK)));
            surfaceNodes.put(fh.getSn(),ids);
            for(int i=1;i<ids.size();i++){line(ids.get(i-1),ids.get(i),walkSpeed);line(ids.get(i),ids.get(i-1),walkSpeed);}
        }
        // Shared endpoints are physically continuous, even where WZ divides a slope into tiny pieces.
        int groundCount=points.size();
        for(int a=0;a<groundCount;a++)for(int b=0;b<groundCount;b++)if(a!=b) {
            Point p=points.get(a),q=points.get(b);
            if(p.foothold!=q.foothold&&p.x==q.x&&p.y==q.y)edge(a,b,List.of(new Frame(q,0,0,1)));
        }
        for(var rope:map.getLadderRopes()) {
            int top=Math.min(rope.getY1(),rope.getY2()), bottom=Math.max(rope.getY1(),rope.getY2());
            var ys=new TreeSet<Integer>();ys.add(top);ys.add(bottom);
            for(int y=top+24;y<bottom;y+=24)ys.add(y);
            var ids=new ArrayList<Integer>();
            for(int y:ys)ids.add(node(new Point(rope.getX(),y,0,rope.getL()==1?Motion.LADDER:Motion.ROPE)));
            ropeNodes.put(rope.getSn(),ids);
            for(int id:ids) {
                int y=points.get(id).y;
                if(y-top>12 && bottom-y>12)midClimbNodes.add(id);
            }
            for(int i=1;i<ids.size();i++){line(ids.get(i-1),ids.get(i),walkSpeed);line(ids.get(i),ids.get(i-1),walkSpeed);}
            for(int a=0;a<groundCount;a++) {
                Point p=points.get(a);if(p.x!=rope.getX())continue;
                // Walk onto a ladder/rope only when it physically reaches the supporting surface.
                if(p.y>=top-6&&p.y<=bottom+12) {
                    int nearest=nearest(ids,p.x,Math.clamp(p.y,top,bottom));
                    line(a,nearest,walkSpeed);line(nearest,a,walkSpeed);
                }
            }
        }
        // Inputs are normal left/right/stationary jumps, including rope dismounts.
        int count=points.size();
        for(int a=0;a<count;a++)for(int direction:new int[]{-1,0,1})trajectory(a,direction,false,false);
        // A down-jump is available only on surfaces whose native WZ flags permit passing through.
        for(int a=0;a<groundCount;a++) {
            var fh=surface(points.get(a).foothold);
            if(fh.getForbidFallDown()==0 && fh.getCantThrough()==0) trajectory(a,0,true,true);
        }
        // Walking off an actual edge never drops through the supporting platform.
        for(int a=0;a<groundCount;a++)for(int direction:new int[]{-1,1}) {
            Point p=points.get(a);var fh=surface(p.foothold);
            if((direction<0&&p.x==fh.getX1())||(direction>0&&p.x==fh.getX2()))trajectory(a,direction,true,false);
        }
    }
    private Foothold surface(int id) {return map.getFootholds().stream().filter(f->f.getSn()==id).findFirst().orElseThrow();}
    private int nearest(List<Integer> ids,double x,double y) {return ids.stream().min(Comparator.comparingDouble(i->Math.abs(points.get(i).x-x)+Math.abs(points.get(i).y-y))).orElseThrow();}
    private void line(int from,int to,double speed) {
        Point a=points.get(from),b=points.get(to);double distance=Math.hypot(b.x-a.x,b.y-a.y);
        int total=Math.max(1,(int)Math.ceil(distance/speed*1000));
        var frames=new ArrayList<Frame>();
        for(int elapsed=0;elapsed<total;elapsed+=FRAME_MS) {
            int dt=Math.min(FRAME_MS,total-elapsed);double fraction=(elapsed+dt)/(double)total;
            // Keep the climbing pose until the character actually reaches the platform.
            boolean steppingOff=a.motion!=Motion.WALK&&b.motion==Motion.WALK&&elapsed+dt<total;
            var p=new Point((int)Math.round(a.x+(b.x-a.x)*fraction),(int)Math.round(a.y+(b.y-a.y)*fraction),
                    steppingOff?a.foothold:b.foothold,steppingOff?a.motion:b.motion);
            frames.add(new Frame(p,(int)Math.round((b.x-a.x)*1000.0/total),(int)Math.round((b.y-a.y)*1000.0/total),dt));
        }
        edge(from,to,frames);
    }
    private void trajectory(int from,int direction,boolean falling,boolean dropThrough) {
        Point origin=points.get(from);
        // A hanging player climbs vertically; jumping off requires a horizontal direction.
        boolean hanging=origin.motion!=Motion.WALK;
        if(hanging && direction==0)return;
        // A map can require normal climbs and lateral releases, without any upward launch.
        boolean release=hanging && climbExit==ClimbExit.CLIMB_OR_DROP;
        double vx=direction*walkSpeed;
        double x=origin.x,y=origin.y+(dropThrough?1:0),vy=falling||release?0:-jumpSpeed;
        var frames=new ArrayList<Frame>();
        for(int step=0;step<100;step++) {
            double dt=FRAME_MS/1000.0;
            double nx=x+vx*dt,ny=y+vy*dt+0.5*physics.getGravityAcc()*dt*dt;
            double nextVy=Math.min(physics.getFallSpeed(),vy+physics.getGravityAcc()*dt);
            if(wallCrossed(x,y,nx,ny))return;
            // Grab a rope that the actual trajectory intersects, then climb to its nearest graph sample.
            for(var rope:map.getLadderRopes()) {
                if(origin.motion!=Motion.WALK&&step<3)continue;
                var intersection=ropeGrabFraction(x,y,nx,ny,rope.getX(),Math.min(rope.getY1(),rope.getY2()),Math.max(rope.getY1(),rope.getY2()));
                if(intersection.isPresent()) {
                    double t=intersection.getAsDouble();int grabY=(int)Math.round(y+(ny-y)*t);
                    int to=nearest(ropeNodes.get(rope.getSn()),rope.getX(),grabY);
                    var copy=new ArrayList<>(frames);
                    var grab=new Point(rope.getX(),grabY,0,rope.getL()==1?Motion.LADDER:Motion.ROPE);
                    copy.add(new Frame(grab,0,0,Math.max(1,(int)Math.round(FRAME_MS*t))));
                    Point end=points.get(to);int duration=Math.max(1,(int)Math.ceil(Math.abs(end.y-grab.y)/walkSpeed*1000));
                    copy.add(new Frame(end,0,Integer.signum(end.y-grab.y)*(int)walkSpeed,duration));
                    edge(from,to,copy);
                }
            }
            if(ny>y) {
                Foothold landing=null;double fraction=2;
                for(var fh:map.getFootholds()) {
                    if(fh.isWall()||fh.getX2()<=fh.getX1())continue;
                    double slope=(fh.getY2()-fh.getY1())/(double)(fh.getX2()-fh.getX1());
                    double denominator=(ny-y)-slope*(nx-x);if(denominator<=0)continue;
                    double t=(fh.getY1()+slope*(x-fh.getX1())-y)/denominator;
                    double ix=x+t*(nx-x);
                    if(!(falling&&step==0&&t<0.00001&&fh.getSn()==origin.foothold) && t>=0&&t<=1&&ix>=fh.getX1()&&ix<=fh.getX2()&&t<fraction) {landing=fh;fraction=t;}
                }
                if(landing!=null) {
                    double lx=x+fraction*(nx-x);int ly=landing.getYFromX((int)Math.round(lx));
                    int to=nearest(surfaceNodes.get(landing.getSn()),lx,ly);
                    frames.add(new Frame(new Point((int)Math.round(lx),ly,landing.getSn(),Motion.WALK),(int)vx,0,FRAME_MS));
                    Point end=points.get(to);int duration=Math.max(1,(int)Math.ceil(Math.abs(end.x-lx)/walkSpeed*1000));
                    frames.add(new Frame(end,Integer.signum(end.x-(int)lx)*(int)walkSpeed,0,duration));
                    edge(from,to,frames);return;
                }
            }
            frames.add(new Frame(new Point((int)Math.round(nx),(int)Math.round(ny),0,dropThrough&&step==0?Motion.DROP:Motion.AIR),(int)vx,(int)nextVy,FRAME_MS));
            x=nx;y=ny;vy=nextVy;
        }
    }
    // A 50-ms simulation step can cross a narrow rope grab area between samples.
    // Clip the entire movement segment against the native rope, preserving normal jump speed.
    static OptionalDouble ropeGrabFraction(double x,double y,double nx,double ny,int ropeX,int top,int bottom) {
        double enter=0,leave=1;
        double[] a={x,y},d={nx-x,ny-y},lo={ropeX-5,top},hi={ropeX+5,bottom};
        for(int axis=0;axis<2;axis++){
            if(Math.abs(d[axis])<1e-9){if(a[axis]<lo[axis] || a[axis]>hi[axis])return OptionalDouble.empty();}
            else {
                double t1=(lo[axis]-a[axis])/d[axis],t2=(hi[axis]-a[axis])/d[axis];
                enter=Math.max(enter,Math.min(t1,t2));leave=Math.min(leave,Math.max(t1,t2));
                if(enter>leave)return OptionalDouble.empty();
            }
        }
        return OptionalDouble.of(enter);
    }
    private boolean wallCrossed(double x,double y,double nx,double ny) {
        for(var fh:map.getFootholds())if(fh.isWall()&&fh.isIntersect((int)Math.round(x),(int)Math.round(y),(int)Math.round(nx),(int)Math.round(ny)))return true;
        return false;
    }

    private static final int CACHE_SCHEMA = 2;
    private static final int CACHE_MAGIC = 0x4f544e47;
    private static final System.Logger CACHE_LOG = System.getLogger(CrewNavigation.class.getName());

    private static java.nio.file.Path cacheRoot() {
        return java.nio.file.Path.of(System.getProperty("otono.terrain.cache",java.nio.file.Path.of(kinoko.server.ServerConfig.DATA_DIRECTORY,"terrain-cache").toString()));
    }

    private java.nio.file.Path cacheFile(int speed, int jump) throws java.io.IOException {
        if (physics != kinoko.provider.MapProvider.getPhysicsConstants()
                || map.isSwim() || map.isFly() || map.getFieldType() == FieldType.DYNAMICFOOTHOLD) return null;
        int key = map.getMapId();
        var link = kinoko.provider.MapProvider.getMapLink(key);
        if (link.isPresent()) {
            var base = kinoko.provider.MapProvider.getMapInfo(link.get()).orElse(null);
            if (base != null && !base.isFly() && !base.isSwim() && base.getFieldType() != FieldType.DYNAMICFOOTHOLD
                    && map.getFootholds().equals(base.getFootholds()) && map.getLadderRopes().equals(base.getLadderRopes()))
                key = base.getMapId();
        }
        return cacheRoot().resolve("nav-" + CACHE_SCHEMA + "-" + dataIdentity()).resolve(
                key + "-" + speed + "-" + jump + "-" + climbExit.name() + ".bin.gz");
    }

    private static String mapIdentity;
    private static synchronized String dataIdentity() throws java.io.IOException {
        if (mapIdentity != null) return mapIdentity;
        var archive = kinoko.provider.MapProvider.MAP_WZ;
        try {
            var sha = java.security.MessageDigest.getInstance("SHA-256");
            try (var input = new java.security.DigestInputStream(java.nio.file.Files.newInputStream(archive), sha)) {
                input.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return mapIdentity = java.util.HexFormat.of().formatHex(sha.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private boolean readGraph(int speed, int jump) {
        try {
            if (!java.nio.file.Files.isDirectory(cacheRoot())) return false;
            var file = cacheFile(speed,jump);
            if (file == null || !java.nio.file.Files.isRegularFile(file)) return false;
            try (var in = new java.io.DataInputStream(new java.util.zip.GZIPInputStream(
                    new java.io.BufferedInputStream(java.nio.file.Files.newInputStream(file))))) {
                if(in.readInt()!=CACHE_MAGIC || in.readInt()!=CACHE_SCHEMA || in.readInt()!=speed ||
                    in.readInt()!=jump || in.readInt()!=climbExit.ordinal()) throw new java.io.IOException("wrong graph profile");
                int n = count(in, 250_000);
                var newPoints = new ArrayList<Point>(n);
                var newEdges = new ArrayList<List<Edge>>(n);
                var newSurfaces = new HashMap<Integer,List<Integer>>();
                var newMid = new HashSet<Integer>();
                int frameBudget = 12_000_000;
                for(int from=0;from<n;from++){
                    var p=readPoint(in);
                    newPoints.add(p);
                    if(p.motion()==Motion.WALK) newSurfaces.computeIfAbsent(p.foothold(),k->new ArrayList<>()).add(from);
                    if(in.readBoolean())newMid.add(from);
                    int k=count(in,4096); var outgoing=new ArrayList<Edge>(k);
                    for(int j=0;j<k;j++){
                        int to=in.readInt();
                        if(to<0||to>=n||to==from)throw new java.io.IOException("invalid graph edge");
                        int size=count(in,2048);
                        frameBudget-=size;
                        if(size==0||frameBudget<0)throw new java.io.IOException("invalid frame count");
                        var frames=new ArrayList<Frame>(size);
                        for(int f=0;f<size;f++){
                            var fp=readPoint(in);int vx=in.readInt(),vy=in.readInt(),ms=in.readInt();
                            if(ms<=0)throw new java.io.IOException("invalid frame duration");
                            frames.add(new Frame(fp,vx,vy,ms));
                        }
                        outgoing.add(new Edge(from,to,List.copyOf(frames)));
                    }
                    newEdges.add(List.copyOf(outgoing));
                }
                if(in.read()!=-1)throw new java.io.IOException("trailing graph data");
                points.addAll(newPoints);edges.addAll(newEdges);surfaceNodes.putAll(newSurfaces);midClimbNodes.addAll(newMid);
                if(Boolean.getBoolean("otono.terrain.trace"))
                    CACHE_LOG.log(System.Logger.Level.INFO,"terrain cache HIT map={0} nodes={1} file={2}",map.getMapId(),n,file.getFileName());
                return true;
            }
        } catch (java.io.IOException | IllegalArgumentException e) {
            CACHE_LOG.log(System.Logger.Level.WARNING,"terrain cache ignored: "+e.getMessage());
            return false;
        }
    }

    java.nio.file.Path saveGraph(int speed,int jump) throws java.io.IOException {
        var file=cacheFile(speed,jump);
        if(file==null)return null;
        java.nio.file.Files.createDirectories(file.getParent());
        var scratch=java.nio.file.Files.createTempFile(file.getParent(),"nav-",".partial");
        try {
            try(var out=new java.io.DataOutputStream(new java.util.zip.GZIPOutputStream(
                    new java.io.BufferedOutputStream(java.nio.file.Files.newOutputStream(scratch))))) {
                out.writeInt(CACHE_MAGIC);out.writeInt(CACHE_SCHEMA);out.writeInt(speed);
                out.writeInt(jump);out.writeInt(climbExit.ordinal());out.writeInt(points.size());
                for(int from=0;from<points.size();from++){
                    writePoint(out,points.get(from));out.writeBoolean(midClimbNodes.contains(from));
                    out.writeInt(edges.get(from).size());
                    for(var e:edges.get(from)){
                        out.writeInt(e.to());out.writeInt(e.frames().size());
                        for(var f:e.frames()){
                            writePoint(out,f.point());out.writeInt(f.vx());out.writeInt(f.vy());out.writeInt(f.milliseconds());
                        }
                    }
                }
            }
            try { java.nio.file.Files.move(scratch,file,java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            catch (java.nio.file.AtomicMoveNotSupportedException e) {
                java.nio.file.Files.move(scratch,file,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return file;
        } finally { java.nio.file.Files.deleteIfExists(scratch); }
    }

    private static int count(java.io.DataInputStream in,int max)throws java.io.IOException{
        int n=in.readInt();if(n<0||n>max)throw new java.io.IOException("graph count out of range");return n;
    }
    private static final Motion[] CACHE_MOTIONS=Motion.values();
    private static Point readPoint(java.io.DataInputStream in)throws java.io.IOException{
        int x=in.readInt(),y=in.readInt(),fh=in.readInt(),motion=in.readUnsignedByte();
        if(motion>=CACHE_MOTIONS.length)throw new java.io.IOException("unknown motion flag");
        return new Point(x,y,fh,CACHE_MOTIONS[motion]);
    }
    private static void writePoint(java.io.DataOutputStream out,Point p)throws java.io.IOException{
        out.writeInt(p.x());out.writeInt(p.y());out.writeInt(p.foothold());out.writeByte(p.motion().ordinal());
    }
}
