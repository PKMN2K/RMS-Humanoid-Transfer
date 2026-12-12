package com.hiveworkshop.wc3.gui.modeledit.cutpaste;

import java.awt.Point;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.geom.Point2D.Double;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.TransferHandler;

import com.hiveworkshop.wc3.gui.modeledit.CoordinateSystem;
import com.hiveworkshop.wc3.gui.modeledit.Viewport;
import com.hiveworkshop.wc3.gui.modeledit.actions.newsys.ModelStructureChangeListener;
import com.hiveworkshop.wc3.gui.modeledit.newstuff.GeosetVertexModelEditor;
import com.hiveworkshop.wc3.gui.modeledit.newstuff.GeosetVertexSelectionManager;
import com.hiveworkshop.wc3.gui.modeledit.newstuff.ModelEditorNotifier;
import com.hiveworkshop.wc3.gui.modeledit.newstuff.PivotPointModelEditor;
import com.hiveworkshop.wc3.gui.modeledit.newstuff.PivotPointSelectionManager;
import com.hiveworkshop.wc3.mdl.Bone;
import com.hiveworkshop.wc3.mdl.Camera;
import com.hiveworkshop.wc3.mdl.EditableModel;
import com.hiveworkshop.wc3.mdl.Geoset;
import com.hiveworkshop.wc3.mdl.GeosetVertex;
import com.hiveworkshop.wc3.mdl.GeosetVertexBoneLink;
import com.hiveworkshop.wc3.mdl.IdObject;
import com.hiveworkshop.wc3.mdl.Triangle;
import com.hiveworkshop.wc3.mdl.Vertex;
import com.hiveworkshop.wc3.mdl.v2.ModelView;
import com.hiveworkshop.wc3.mdl.v2.ModelViewManager;

public class ViewportTransferHandler extends TransferHandler {
	private boolean keepGeosetsSeparate;

	public void setKeepGeosetsSeparate(final boolean separate) {
		keepGeosetsSeparate = separate;
	}

	/** Transfer ownership as well as geometry. The clipboard model is temporary. */
	List<Geoset> pasteGeosets(final EditableModel pasted, final EditableModel target) {
		final List<Geoset> added = new ArrayList<>();
		for (final Geoset g : pasted.getGeosets()) {
			Geoset merge = null;
			if (!keepGeosetsSeparate && g.getMaterial() != null) {
				for (final Geoset candidate : target.getGeosets()) {
					if (g.getMaterial().equals(candidate.getMaterial())) {
						merge = candidate;
						break;
					}
				}
			}
			if (merge == null) {
				target.add(g);
				if (g.getGeosetAnim() != null && !target.contains(g.getGeosetAnim())) {
					target.add(g.getGeosetAnim());
				}
				added.add(g);
			} else {
				for (final GeosetVertex vertex : g.getVertices()) {
					vertex.setGeoset(merge);
					merge.add(vertex);
				}
				for (final Triangle triangle : g.getTriangles()) {
					triangle.setGeoset(merge);
					merge.add(triangle);
				}
			}
		}
		return added;
	}


	/**
	 * Perform the actual data import.
	 */
	@Override
	public boolean importData(final TransferHandler.TransferSupport info) {
		String data = null;
		EditableModel pastedModel = null;

		// If we can't handle the import, bail now.
		if (!canImport(info)) {
			return false;
		}

		final Viewport list = (Viewport) info.getComponent();
		final ModelView modelView = list.getModelView();
		// Fetch the data -- bail if this fails
		try {
			data = (String) info.getTransferable().getTransferData(DataFlavor.stringFlavor);
			pastedModel = EditableModel.read(new ByteArrayInputStream(data.getBytes()));
		} catch (final UnsupportedFlavorException ufe) {
			System.out.println("importData: unsupported data flavor");
			return false;
		} catch (final IOException ioe) {
			System.out.println("importData: I/O exception");
			return false;
		}

		if (info.isDrop()) { // This is a drop
			final Viewport.DropLocation dl = (Viewport.DropLocation) info.getDropLocation();
			final Point dropPoint = dl.getDropPoint();
			pasteModelIntoViewport(pastedModel, list, dropPoint, list.getModelStructureChangeListener());
			return true;
		} else { // This is a paste
			pasteModelIntoViewport(pastedModel, list, list.getLastMouseMotion(),
					list.getModelStructureChangeListener());
			return true;
		}
	}

	private void pasteModelIntoViewport(final EditableModel pastedModel, final Viewport viewport, final Point dropPoint,
			final ModelStructureChangeListener modelStructureChangeListener) {
		final ModelViewManager pastedModelView = new ModelViewManager(pastedModel);
		for (final IdObject object : pastedModel.getIdObjects()) {
			pastedModelView.makeIdObjectVisible(object);
		}
		for (final Camera object : pastedModel.getCameras()) {
			pastedModelView.makeCameraVisible(object);
		}
		final ModelEditorNotifier modelEditorNotifier = new ModelEditorNotifier();
		modelEditorNotifier.subscribe(new GeosetVertexModelEditor(pastedModelView, null,
				new GeosetVertexSelectionManager(), viewport.getModelStructureChangeListener()));
		modelEditorNotifier.subscribe(new PivotPointModelEditor(pastedModelView, null, new PivotPointSelectionManager(),
				viewport.getModelStructureChangeListener()));
		modelEditorNotifier.selectAll();
		final Double geomPoint = CoordinateSystem.Util.geom(viewport, dropPoint);
		final Vertex vertex = new Vertex(0, 0, 0);
		vertex.setCoord(viewport.getPortFirstXYZ(), geomPoint.x);
		vertex.setCoord(viewport.getPortSecondXYZ(), geomPoint.y);
		modelEditorNotifier.setPosition(modelEditorNotifier.getSelectionCenter(), vertex.x, vertex.y, vertex.z);

		// this is the model they're actually working on
		final ModelView currentModelView = viewport.getModelView();
		final List<Geoset> geosetsAdded = pasteGeosets(pastedModel, currentModelView.getModel());
		for (final IdObject idObject : pastedModel.getIdObjects()) {
			currentModelView.getModel().add(idObject);
		}
		modelStructureChangeListener.nodesAdded(pastedModel.getIdObjects());
		for (final Camera idObject : pastedModel.getCameras()) {
			currentModelView.getModel().add(idObject);
		}
		modelStructureChangeListener.camerasAdded(pastedModel.getCameras());
		// Rebuild each receiving matrix list once, including the existing parts we merged into.
		final LinkedHashSet<Geoset> affected = new LinkedHashSet<>(geosetsAdded);
		for (final Geoset pastedGeoset : pastedModel.getGeosets()) {
			if (!pastedGeoset.getVertices().isEmpty()) {
				affected.add(pastedGeoset.getVertex(0).getGeoset());
			}
		}
		for (final Geoset owner : affected) {
			owner.applyVerticesToMatrices(currentModelView.getModel(), false);
		}
		modelStructureChangeListener.geosetsAdded(geosetsAdded);
	}

	/**
	 * Bundle up the data for export.
	 */
	@Override
	protected Transferable createTransferable(final JComponent c) {
		final Viewport viewport = (Viewport) c;
		final EditableModel stringableModel = new EditableModel("CopyPastedModelData");
		stringableModel.setFormatVersion(viewport.getModelView().getModel().getFormatVersion());

		final CopiedModelData copySelection = viewport.getModelEditor().copySelection();
		final Bone dummyBone = new Bone("CopiedModelDummy");
		final List<Vertex> verticesInNewMesh = new ArrayList<>();
		for (final Geoset geoset : copySelection.getGeosets()) {
			stringableModel.add(geoset);
			verticesInNewMesh.addAll(geoset.getVertices());
			for (final GeosetVertex geosetVertex : geoset.getVertices()) {
				final List<GeosetVertexBoneLink> links = geosetVertex.getLinks();
				for (int i = links.size() - 1; i >= 0; i--) {
					final GeosetVertexBoneLink link = links.get(i);
					if (!copySelection.getIdObjects().contains(link.bone)) {
						links.remove(i);
					}
				}
				if (links.isEmpty()) {
					geosetVertex.addBoneAttachment((short) 255, dummyBone);
					if (!stringableModel.contains(dummyBone)) {
						stringableModel.add(dummyBone);
					}
				}
			}
		}
		for (final IdObject object : copySelection.getIdObjects()) {
			stringableModel.add(object);
			verticesInNewMesh.add(object.getPivotPoint());
		}
		for (final Camera camera : copySelection.getCameras()) {
			stringableModel.add(camera);
			verticesInNewMesh.add(camera.getPosition());
		}
		dummyBone.setPivotPoint(Vertex.centerOfGroup(verticesInNewMesh));
		final ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
		stringableModel.printTo(outputStream, false);
		final byte[] byteArray = outputStream.toByteArray();
		final String value = new String(byteArray);
		return new StringSelection(value);
	}

	/**
	 * The list handles both copy and move actions.
	 */
	@Override
	public int getSourceActions(final JComponent c) {
		return COPY_OR_MOVE;
	}

	/**
	 * When the export is complete, remove the old list entry if the action was a
	 * move.
	 */
	@Override
	protected void exportDone(final JComponent c, final Transferable data, final int action) {
		if (action != MOVE) {
			return;
		}
		// final JList list = (JList) c;
		// final DefaultListModel model = (DefaultListModel) list.getModel();
		// final int index = list.getSelectedIndex();
		// model.remove(index);
	}

	/**
	 * We only support importing strings.
	 */
	@Override
	public boolean canImport(final TransferHandler.TransferSupport support) {
		// we only import Strings
		if (!support.isDataFlavorSupported(DataFlavor.stringFlavor)) {
			return false;
		}
		return true;
	}
}